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
    private var searchJob: Job? = null

    fun setTarget(target: MapTarget) {
        searchJob?.cancel()
        _ui.value = _ui.value.copy(target = target, results = emptyList(), isSearching = false, searchMessage = null)
    }

    fun setQuery(query: String) {
        if (query.trim().length < 3) {
            searchJob?.cancel()
            _ui.value = _ui.value.copy(query = query, results = emptyList(), isSearching = false, searchMessage = null)
        } else {
            _ui.value = _ui.value.copy(query = query)
        }
    }

    fun search() {
        val query = _ui.value.query.trim()
        if (query.length < 3) {
            searchJob?.cancel()
            _ui.value = _ui.value.copy(isSearching = false, searchMessage = "Type at least 3 characters.", results = emptyList())
            return
        }
        searchJob?.cancel()
        _ui.value = _ui.value.copy(isSearching = true, searchMessage = null)
        searchJob = viewModelScope.launch {
            try {
                val results = withContext(Dispatchers.IO) { GeocodingManager.search(query) }
                _ui.value = _ui.value.copy(
                    isSearching = false,
                    results = results,
                    searchMessage = if (results.isEmpty()) "No matches. Try a landmark, road or society name." else null
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(
                    isSearching = false,
                    results = emptyList(),
                    searchMessage = GeocodingManager.searchErrorMessage(e)
                )
            }
        }
    }

    fun selectResult(place: Place) {
        searchJob?.cancel()
        applyPlace(place, _ui.value.target)
        val next = if (_ui.value.target == MapTarget.PICKUP) MapTarget.DROPOFF else MapTarget.PICKUP
        _ui.value = _ui.value.copy(target = next, results = emptyList(), isSearching = false, query = "", searchMessage = null)
    }

    fun onMapTap(point: Coordinate, target: MapTarget, context: Context) {
        viewModelScope.launch {
            val place = placeForPoint(point, context, "Pinned on map")
            applyPlace(place, target)
        }
    }

    fun onMarkerDragged(point: Coordinate, target: MapTarget, context: Context) {
        viewModelScope.launch {
            val place = placeForPoint(point, context, "Moved marker")
            applyPlace(place, target)
        }
    }

    fun useGpsAsPickup(context: Context) {
        _ui.value = _ui.value.copy(gpsMessage = "Getting one GPS fix…")
        viewModelScope.launch {
            when (val result = AppLocationManager.currentFix(context)) {
                is LocationResult.Success -> {
                    val fix = result.fix
                    RideSessionRepository.setRider(fix)
                    val point = Coordinate(fix.latitude, fix.longitude)
                    val place = placeForPoint(point, context, "Current GPS location")
                    applyPlace(place, MapTarget.PICKUP)
                    _ui.value = _ui.value.copy(gpsMessage = AppLocationManager.describe(fix))
                }
                is LocationResult.Failure -> _ui.value = _ui.value.copy(gpsMessage = result.message)
            }
        }
    }

    fun calculate(context: Context) = CalculationCoordinator.calculate(context)

    fun dismissError() = RideSessionRepository.setError(null)

    fun clearRide() {
        searchJob?.cancel()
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
