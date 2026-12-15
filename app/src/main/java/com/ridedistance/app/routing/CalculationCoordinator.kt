package com.ridedistance.app.routing

import android.content.Context
import com.ridedistance.app.data.RideSession
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.LocationFix
import com.ridedistance.app.location.AppLocationManager
import com.ridedistance.app.location.LocationResult
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.PermissionHelper
import com.ridedistance.app.utils.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean

object CalculationCoordinator {
    private const val CALCULATION_TIMEOUT_MS = 45_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)

    // Newest-wins queue of one: a calculate() that arrives while another
    // calculation is running (e.g. auto-detect found a new ride while a
    // manual calculation is in flight) is not dropped — it re-runs with
    // the then-current session as soon as the running one finishes. The
    // generation guard already discards the older result.
    private val pending = AtomicBoolean(false)
    @Volatile private var pendingContext: Context? = null

    /** Fire-and-forget entry point used by both Compose UI and the overlay service. */
    fun calculate(context: Context) {
        if (!running.compareAndSet(false, true)) {
            pendingContext = context.applicationContext
            pending.set(true)
            return
        }
        // Snapshot the inputs and their generation together, before going
        // async: if the rider edits pickup/drop-off/demo (or clears the
        // ride) while this runs, the generation moves on and the result or
        // error below is discarded instead of overwriting the newer edit.
        val snapshot = RideSessionRepository.session.value
        val generation = snapshot.generation
        RideSessionRepository.setCalculatingIfGeneration(generation, true)
        val appContext = context.applicationContext
        scope.launch {
            try {
                runCalculation(appContext, snapshot, generation)
            } finally {
                // Only reset the flag for the generation this calculation
                // belongs to. If the generation changed, the edit that
                // changed it already reset isCalculating (or a newer
                // calculation owns the flag now) and clearing it here would
                // hide that newer calculation. Reset before releasing
                // `running` so a calculation started immediately after
                // cannot have its flag cleared by this one.
                RideSessionRepository.setCalculatingIfGeneration(generation, false)
                running.set(false)
                if (pending.compareAndSet(true, false)) {
                    pendingContext?.let { calculate(it) }
                }
            }
        }
    }

    private suspend fun runCalculation(context: Context, snapshot: RideSession, generation: Long) {
        try {
            withTimeout(CALCULATION_TIMEOUT_MS) {
                calculateInternal(context, snapshot, generation)
            }
        } catch (e: TimeoutCancellationException) {
            if (!RideSessionRepository.setErrorIfGeneration(
                    generation,
                    "Calculation timed out. Check your connection and tap Calculate again."
                )
            ) {
                notifyLocationsChanged(snapshot)
            }
        } catch (e: CancellationException) {
            // Genuine cancellation is not an error; let it propagate. The
            // finally in calculate() still resets the running/calculating
            // state for this generation.
            throw e
        } catch (e: Exception) {
            if (!RideSessionRepository.setErrorIfGeneration(generation, context.toUserMessage(e))) {
                notifyLocationsChanged(snapshot)
            }
        }
    }

    private suspend fun calculateInternal(context: Context, snapshot: RideSession, generation: Long) {
        val pickup = snapshot.pickup
        val dropoff = snapshot.dropoff
        if (pickup == null || dropoff == null) {
            if (!RideSessionRepository.setErrorIfGeneration(
                    generation,
                    "Select pickup and drop-off first."
                )
            ) {
                notifyLocationsChanged(snapshot)
            }
            return
        }

        var locationWarning: String? = null
        var current = snapshot.rider

        val gpsEnabled = SettingsRepository.isGpsEnabled()
        if (snapshot.demoMode) {
            // Keep the demo self-consistent: use the labelled sample rider,
            // not the phone's real GPS position.
            if (current == null) {
                locationWarning = "Demo rider location is missing. Load demo locations again."
            }
        } else if (gpsEnabled && PermissionHelper.hasLocationPermission(context)) {
            when (val result = AppLocationManager.currentFix(context)) {
                is LocationResult.Success -> {
                    current = result.fix
                    // Guarded by generation: if the ride was edited, cleared
                    // or demo-loaded while the fix was fetched, this real
                    // fix must not overwrite that newer rider.
                    RideSessionRepository.setRiderIfGeneration(generation, result.fix)
                    if (!AppLocationManager.isFresh(result.fix)) {
                        locationWarning = ErrorMessages.STALE_GPS
                    }
                }
                is LocationResult.Failure -> {
                    current = null
                    RideSessionRepository.setRiderIfGeneration(generation, null)
                    locationWarning = "${result.message} Pickup distance was not calculated."
                }
            }
        } else if (!gpsEnabled) {
            current = null
            locationWarning = "GPS is disabled in Settings. Pickup distance was not calculated."
        } else {
            current = null
            locationWarning = ErrorMessages.LOCATION_DENIED
        }

        // Inputs changed while locating: the route would belong to the old
        // locations, so don't spend a routing request on it.
        if (RideSessionRepository.currentGeneration != generation) {
            notifyLocationsChanged(snapshot)
            return
        }

        // One OSRM request for both legs (rider -> pickup -> drop-off),
        // or pickup -> drop-off only when there is no rider fix.
        val rideRoute = RoutingManager.routeRide(
            rider = current?.toCoordinate(),
            pickup = pickup.toCoordinate(),
            dropoff = dropoff.toCoordinate()
        )

        // Apply only if the generation is unchanged, checked atomically
        // with the write. This subsumes the previous pickup/drop-off
        // comparison (any such edit bumps the generation) and also covers
        // demo toggles and clear-then-reselect-the-same-places.
        val applied = RideSessionRepository.setDistancesIfGeneration(
            generation = generation,
            pickupMeters = rideRoute.pickupMeters,
            dropoffMeters = rideRoute.dropoffMeters,
            points = rideRoute.points,
            warning = locationWarning
        )
        if (!applied) {
            notifyLocationsChanged(snapshot)
        }
    }

    /**
     * Previous stale-result behaviour, kept for when a calculation is
     * discarded because the locations moved on: tell the rider to calculate
     * again. Checked inside the atomic update so a ride cleared in the
     * meantime does not get a message resurrected on it, and a generation
     * change that left the locations untouched (e.g. demo toggle) stays
     * silent.
     */
    private fun notifyLocationsChanged(snapshot: RideSession) {
        RideSessionRepository.update {
            if (pickup != null && dropoff != null &&
                (pickup != snapshot.pickup || dropoff != snapshot.dropoff)
            ) {
                copy(
                    message = "Locations changed while calculating. Tap Calculate again for the new route.",
                    error = null
                )
            } else {
                this
            }
        }
    }

    private fun LocationFix.toCoordinate() = Coordinate(latitude, longitude)

    private fun com.ridedistance.app.data.model.Place.toCoordinate() =
        Coordinate(latitude, longitude)
}
