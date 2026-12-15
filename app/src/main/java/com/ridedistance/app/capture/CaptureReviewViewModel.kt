package com.ridedistance.app.capture

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.model.MapTarget
import com.ridedistance.app.data.model.Place
import com.ridedistance.app.maps.GeocodingManager
import com.ridedistance.app.routing.CalculationCoordinator
import com.ridedistance.app.utils.ErrorMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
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

    // Latest-wins search job: a new search (either target), a query edit or
    // a selection cancels the previous search so its results cannot land
    // under a newer query/target. One shared job matches the single shared
    // isSearching flag.
    private var searchJob: Job? = null

    // Re-entrancy guard for confirm(): a double-tap (or a tap while the
    // first confirm is still resolving addresses) must not resolve, apply
    // and calculate twice.
    private var confirmInProgress = false

    init {
        val ocr = RideSessionRepository.pendingOcr.value
        _ui.value = _ui.value.copy(
            pickupQuery = ocr?.pickupGuess.orEmpty(),
            dropoffQuery = ocr?.dropoffGuess.orEmpty(),
            message = ocr?.confidenceNote ?: ErrorMessages.LOCATION_NOT_DETECTED
        )
    }

    fun setActiveTarget(target: MapTarget) {
        _ui.value = _ui.value.copy(activeTarget = target)
    }

    fun setQuery(target: MapTarget, value: String) {
        if (value == queryFor(target)) return
        // Editing a query invalidates that target's previous results,
        // selection and error, and any search still answering the old text.
        // While confirming, the confirm snapshot is unaffected and its
        // isSearching progress flag must not be cleared from here.
        if (!confirmInProgress) {
            searchJob?.cancel()
            searchJob = null
        }
        _ui.value = when (target) {
            MapTarget.PICKUP -> _ui.value.copy(
                pickupQuery = value,
                selectedPickup = null,
                pickupResults = emptyList(),
                isSearching = if (confirmInProgress) _ui.value.isSearching else false,
                error = null
            )
            MapTarget.DROPOFF -> _ui.value.copy(
                dropoffQuery = value,
                selectedDropoff = null,
                dropoffResults = emptyList(),
                isSearching = if (confirmInProgress) _ui.value.isSearching else false,
                error = null
            )
        }
    }

    fun search(target: MapTarget) {
        if (confirmInProgress) return
        val query = queryFor(target).trim()
        searchJob?.cancel()
        if (query.length < 3) {
            searchJob = null
            _ui.value = when (target) {
                MapTarget.PICKUP -> _ui.value.copy(
                    isSearching = false,
                    pickupResults = emptyList(),
                    error = "Type at least 3 characters, or choose a detected suggestion."
                )
                MapTarget.DROPOFF -> _ui.value.copy(
                    isSearching = false,
                    dropoffResults = emptyList(),
                    error = "Type at least 3 characters, or choose a detected suggestion."
                )
            }
            return
        }
        _ui.value = _ui.value.copy(isSearching = true, error = null)
        searchJob = viewModelScope.launch {
            val myJob = currentCoroutineContext()[Job]
            try {
                val results = withContext(Dispatchers.IO) { GeocodingManager.search(query) }
                // A superseded search normally dies with CancellationException
                // above; this guard covers a response that raced the cancel.
                if (searchJob !== myJob) return@launch
                _ui.value = when (target) {
                    MapTarget.PICKUP -> _ui.value.copy(isSearching = false, pickupResults = results)
                    MapTarget.DROPOFF -> _ui.value.copy(isSearching = false, dropoffResults = results)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (searchJob !== myJob) return@launch
                _ui.value = _ui.value.copy(isSearching = false, error = GeocodingManager.searchErrorMessage(e))
            }
        }
    }

    fun select(target: MapTarget, place: Place) {
        // A selection wins over any search still in flight, whose results
        // must not replace the list the rider just picked from.
        if (!confirmInProgress) {
            searchJob?.cancel()
            searchJob = null
        }
        _ui.value = when (target) {
            MapTarget.PICKUP -> _ui.value.copy(
                selectedPickup = place,
                isSearching = if (confirmInProgress) _ui.value.isSearching else false,
                error = null
            )
            MapTarget.DROPOFF -> _ui.value.copy(
                selectedDropoff = place,
                isSearching = if (confirmInProgress) _ui.value.isSearching else false,
                error = null
            )
        }
    }

    fun confirm(context: Context) {
        if (confirmInProgress) return
        confirmInProgress = true
        // Snapshot selections and queries up front so edits made while the
        // first address is resolving cannot change what the second resolve
        // (or the applied ride) uses.
        val selectedPickup = _ui.value.selectedPickup
        val selectedDropoff = _ui.value.selectedDropoff
        val pickupQuery = _ui.value.pickupQuery
        val dropoffQuery = _ui.value.dropoffQuery
        searchJob?.cancel()
        searchJob = null
        viewModelScope.launch {
            try {
                var pickup = selectedPickup
                var dropoff = selectedDropoff
                _ui.value = _ui.value.copy(error = null, isSearching = true)

                if (pickup == null) pickup = resolveOrNull(MapTarget.PICKUP, pickupQuery)
                if (dropoff == null) dropoff = resolveOrNull(MapTarget.DROPOFF, dropoffQuery)

                if (pickup == null || dropoff == null) return@launch

                RideSessionRepository.setPickup(pickup)
                RideSessionRepository.setDropoff(dropoff)
                CalculationCoordinator.calculate(context)
                _finished.tryEmit(Unit)
            } finally {
                confirmInProgress = false
                _ui.value = _ui.value.copy(isSearching = false)
            }
        }
    }

    private suspend fun resolveOrNull(target: MapTarget, rawQuery: String): Place? {
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            _ui.value = _ui.value.copy(error = ErrorMessages.LOCATION_NOT_DETECTED)
            return null
        }
        val results = try {
            withContext(Dispatchers.IO) { GeocodingManager.search(query, limit = 5) }
        } catch (e: CancellationException) {
            throw e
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
