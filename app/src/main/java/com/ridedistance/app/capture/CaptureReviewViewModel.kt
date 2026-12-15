package com.ridedistance.app.capture

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ridedistance.app.data.OverlayStatusRepository
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.model.MapTarget
import com.ridedistance.app.data.model.Place
import com.ridedistance.app.maps.GeocodingManager
import com.ridedistance.app.overlay.OverlayService
import com.ridedistance.app.routing.CalculationCoordinator
import com.ridedistance.app.utils.ErrorMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReviewUiState(
    val activeTarget: MapTarget = MapTarget.PICKUP,
    val pickupQuery: String = "",
    val dropoffQuery: String = "",
    val pickupResults: List<Place> = emptyList(),
    val dropoffResults: List<Place> = emptyList(),
    val selectedPickup: Place? = null,
    val selectedDropoff: Place? = null,
    val isSearching: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

class CaptureReviewViewModel : ViewModel() {
    private val _ui = MutableStateFlow(ReviewUiState())
    val ui: StateFlow<ReviewUiState> = _ui.asStateFlow()

    private val _finished = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val finished: SharedFlow<Unit> = _finished.asSharedFlow()

    init {
        viewModelScope.launch {
            RideSessionRepository.pendingOcr.collect { ocr ->
                _ui.value = ReviewUiState(
                    pickupQuery = ocr?.pickupGuess.orEmpty(),
                    dropoffQuery = ocr?.dropoffGuess.orEmpty(),
                    message = ocr?.confidenceNote ?: ErrorMessages.LOCATION_NOT_DETECTED
                )
            }
        }
    }

    fun setActiveTarget(target: MapTarget) {
        _ui.value = _ui.value.copy(activeTarget = target)
    }

    fun setQuery(target: MapTarget, value: String) {
        _ui.value = when (target) {
            MapTarget.PICKUP -> _ui.value.copy(pickupQuery = value, selectedPickup = null)
            MapTarget.DROPOFF -> _ui.value.copy(dropoffQuery = value, selectedDropoff = null)
        }
    }

    fun search(target: MapTarget) {
        val query = queryFor(target).trim()
        if (query.length < 3) {
            _ui.value = _ui.value.copy(error = "Type at least 3 characters, or choose a detected suggestion.")
            return
        }
        _ui.value = _ui.value.copy(isSearching = true, error = null)
        viewModelScope.launch {
            try {
                val results = withContext(Dispatchers.IO) { GeocodingManager.search(query) }
                _ui.value = when (target) {
                    MapTarget.PICKUP -> _ui.value.copy(isSearching = false, pickupResults = results)
                    MapTarget.DROPOFF -> _ui.value.copy(isSearching = false, dropoffResults = results)
                }
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(isSearching = false, error = GeocodingManager.searchErrorMessage(e))
            }
        }
    }

    fun select(target: MapTarget, place: Place) {
        _ui.value = when (target) {
            MapTarget.PICKUP -> _ui.value.copy(selectedPickup = place, error = null)
            MapTarget.DROPOFF -> _ui.value.copy(selectedDropoff = place, error = null)
        }
    }

    fun confirm(context: Context) {
        viewModelScope.launch {
            var pickup = _ui.value.selectedPickup
            var dropoff = _ui.value.selectedDropoff
            _ui.value = _ui.value.copy(error = null, isSearching = true)

            if (pickup == null) {
                pickup = resolveOrNull(MapTarget.PICKUP)
                if (pickup != null) {
                    _ui.value = _ui.value.copy(selectedPickup = pickup)
                }
            }
            if (pickup == null) {
                _ui.value = _ui.value.copy(isSearching = false)
                return@launch
            }

            if (dropoff == null) {
                dropoff = resolveOrNull(MapTarget.DROPOFF)
                if (dropoff != null) {
                    _ui.value = _ui.value.copy(selectedDropoff = dropoff)
                }
            }
            _ui.value = _ui.value.copy(isSearching = false)

            if (dropoff == null) return@launch

            RideSessionRepository.setPickup(pickup)
            RideSessionRepository.setDropoff(dropoff)
            CalculationCoordinator.calculate(context)
            if (OverlayStatusRepository.isRunning.value) {
                OverlayService.expand(context)
            }
            _finished.tryEmit(Unit)
        }
    }

    private suspend fun resolveOrNull(target: MapTarget): Place? {
        val query = queryFor(target).trim()
        if (query.isEmpty()) {
            _ui.value = _ui.value.copy(error = ErrorMessages.LOCATION_NOT_DETECTED)
            return null
        }
        val results = try {
            withContext(Dispatchers.IO) { GeocodingManager.search(query, limit = 5) }
        } catch (e: Exception) {
            _ui.value = _ui.value.copy(error = GeocodingManager.searchErrorMessage(e))
            return null
        }
        return when {
            results.isEmpty() -> {
                _ui.value = _ui.value.copy(error = "No address matched “$query”. Edit the text or use the map.")
                null
            }
            results.size == 1 -> results.first()
            else -> {
                _ui.value = _ui.value.copy(
                    error = ErrorMessages.AMBIGUOUS,
                    pickupResults = if (target == MapTarget.PICKUP) results else _ui.value.pickupResults,
                    dropoffResults = if (target == MapTarget.DROPOFF) results else _ui.value.dropoffResults
                )
                null
            }
        }
    }

    private fun queryFor(target: MapTarget): String =
        if (target == MapTarget.PICKUP) _ui.value.pickupQuery else _ui.value.dropoffQuery
}
