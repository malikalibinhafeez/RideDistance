package com.ridedistance.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.MapTarget
import com.ridedistance.app.data.model.Place
import com.ridedistance.app.location.AppLocationManager
import com.ridedistance.app.location.LocationResult
import com.ridedistance.app.maps.GeocodingManager
import com.ridedistance.app.routing.CalculationCoordinator
import com.ridedistance.app.utils.ErrorMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MapUiState(
    val target: MapTarget = MapTarget.PICKUP,
    val query: String = "",
    val results: List<Place> = emptyList(),
    val isSearching: Boolean = false,
    val searchMessage: String? = null,
    val gpsMessage: String? = null
)

class MapViewModel : ViewModel() {
    private val _ui = MutableStateFlow(MapUiState())
    val ui: StateFlow<MapUiState> = _ui.asStateFlow()

    // Latest-wins job refs: starting a new search (or place resolution)
    // cancels the previous one so a slow earlier response can never
    // overwrite a newer query, pin, drag or GPS pickup.
    private var searchJob: Job? = null

    // Map tap, marker drag and GPS pickup all resolve and apply a place, so
    // they share one job: whichever the rider did last is the one that lands.
    private var placeJob: Job? = null

    fun setTarget(target: MapTarget) {
        if (target == _ui.value.target) return
        // Results belong to the previous target's search; an in-flight
        // search must not repopulate them under the new target.
        searchJob?.cancel()
        searchJob = null
        _ui.value = _ui.value.copy(
            target = target,
            results = emptyList(),
            isSearching = false,
            searchMessage = null
        )
    }

    fun setQuery(query: String) {
        if (query == _ui.value.query) return
        // The query changed, so previous results/message are stale and any
        // in-flight search is answering a question nobody asked anymore.
        searchJob?.cancel()
        searchJob = null
        _ui.value = _ui.value.copy(
            query = query,
            results = emptyList(),
            isSearching = false,
            searchMessage = null
        )
    }

    fun search() {
        val query = _ui.value.query.trim()
        searchJob?.cancel()
        if (query.length < 3) {
            searchJob = null
            _ui.value = _ui.value.copy(
                isSearching = false,
                searchMessage = "Type at least 3 characters.",
                results = emptyList()
            )
            return
        }
        _ui.value = _ui.value.copy(isSearching = true, searchMessage = null)
        searchJob = viewModelScope.launch {
            val myJob = currentCoroutineContext()[Job]
            try {
                val results = withContext(Dispatchers.IO) { GeocodingManager.search(query) }
                // A superseded search normally dies with CancellationException
                // above; this guard covers a response that raced the cancel.
                if (searchJob !== myJob) return@launch
                _ui.value = _ui.value.copy(
                    isSearching = false,
                    results = results,
                    searchMessage = if (results.isEmpty()) "No matches. Try a landmark, road or society name." else null
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (searchJob !== myJob) return@launch
                _ui.value = _ui.value.copy(
                    isSearching = false,
                    results = emptyList(),
                    searchMessage = GeocodingManager.searchErrorMessage(e)
                )
            }
        }
    }

    fun selectResult(place: Place) {
        // An explicit selection wins over any pending search or pin/drag/GPS
        // resolution, which must not land afterwards and overwrite it.
        searchJob?.cancel()
        searchJob = null
        placeJob?.cancel()
        placeJob = null
        applyPlace(place, _ui.value.target)
        val next = if (_ui.value.target == MapTarget.PICKUP) MapTarget.DROPOFF else MapTarget.PICKUP
        _ui.value = _ui.value.copy(
            target = next,
            results = emptyList(),
            query = "",
            isSearching = false,
            searchMessage = null,
            gpsMessage = null
        )
    }

    fun onMapTap(point: Coordinate, target: MapTarget, context: Context) {
        resolveAndApply(point, target, context, "Pinned on map")
    }

    fun onMarkerDragged(point: Coordinate, target: MapTarget, context: Context) {
        resolveAndApply(point, target, context, "Moved marker")
    }

    private fun resolveAndApply(point: Coordinate, target: MapTarget, context: Context, fallbackName: String) {
        placeJob?.cancel()
        // A manual pin supersedes any GPS status still on screen.
        _ui.value = _ui.value.copy(gpsMessage = null)
        placeJob = viewModelScope.launch {
            val place = placeForPoint(point, context, fallbackName)
            // If a newer tap/drag/GPS/selection superseded this one while
            // reverse-geocoding, do not apply the stale point.
            ensureActive()
            applyPlace(place, target)
        }
    }

    fun useGpsAsPickup(context: Context) {
        placeJob?.cancel()
        _ui.value = _ui.value.copy(gpsMessage = "Getting one GPS fix…")
        placeJob = viewModelScope.launch {
            when (val result = AppLocationManager.currentFix(context)) {
                is LocationResult.Success -> {
                    ensureActive()
                    val fix = result.fix
                    val point = Coordinate(fix.latitude, fix.longitude)
                    val place = placeForPoint(point, context, "Current GPS location")
                    ensureActive()
                    // Only mutate the session once this GPS pickup is known
                    // to still be the latest intent.
                    RideSessionRepository.setRider(fix)
                    applyPlace(place, MapTarget.PICKUP)
                    _ui.value = _ui.value.copy(gpsMessage = AppLocationManager.describe(fix))
                }
                is LocationResult.Failure -> {
                    ensureActive()
                    _ui.value = _ui.value.copy(gpsMessage = result.message)
                }
            }
        }
    }

    fun calculate(context: Context) = CalculationCoordinator.calculate(context)

    fun clearRide() {
        searchJob?.cancel()
        searchJob = null
        placeJob?.cancel()
        placeJob = null
        RideSessionRepository.clearRide()
        _ui.value = MapUiState()
    }

    private fun applyPlace(place: Place, target: MapTarget) {
        if (target == MapTarget.PICKUP) RideSessionRepository.setPickup(place)
        else RideSessionRepository.setDropoff(place)
    }

    private suspend fun placeForPoint(point: Coordinate, context: Context, fallbackName: String): Place {
        val resolved = withContext(Dispatchers.IO) {
            try {
                GeocodingManager.reverse(point)
            } catch (e: CancellationException) {
                // Cancellation must not be turned into a fallback pin that a
                // superseded tap/drag/GPS job then applies.
                throw e
            } catch (_: Exception) {
                null
            }
        }
        return resolved ?: Place(
            id = "${point.latitude},${point.longitude}",
            name = fallbackName,
            address = String.format(java.util.Locale.US, "%.6f, %.6f", point.latitude, point.longitude),
            latitude = point.latitude,
            longitude = point.longitude
        )
    }

    val gpsHint = ErrorMessages.GPS_DISABLED
}
