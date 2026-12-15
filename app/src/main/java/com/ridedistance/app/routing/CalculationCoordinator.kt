package com.ridedistance.app.routing

import android.content.Context
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.LocationFix
import com.ridedistance.app.location.AppLocationManager
import com.ridedistance.app.location.LocationResult
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.PermissionHelper
import com.ridedistance.app.utils.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

object CalculationCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)

    /** Fire-and-forget entry point used by both Compose UI and the overlay service. */
    fun calculate(context: Context) {
        if (!running.compareAndSet(false, true)) return
        RideSessionRepository.setCalculating(true)
        scope.launch {
            try {
                runCalculation(context.applicationContext)
            } finally {
                running.set(false)
                RideSessionRepository.setCalculating(false)
            }
        }
    }

    private suspend fun runCalculation(context: Context) = withContext(Dispatchers.IO) {
        val snapshot = RideSessionRepository.session.value
        val pickup = snapshot.pickup
        val dropoff = snapshot.dropoff
        if (pickup == null || dropoff == null) {
            RideSessionRepository.setError("Select pickup and drop-off first.")
            return@withContext
        }

        var locationWarning: String? = null
        var current = snapshot.rider

        try {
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
                        RideSessionRepository.setRider(result.fix)
                        if (!AppLocationManager.isFresh(result.fix)) {
                            locationWarning = ErrorMessages.STALE_GPS
                        }
                    }
                    is LocationResult.Failure -> {
                        current = null
                        RideSessionRepository.setRider(null)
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

            // One OSRM request for both legs (rider -> pickup -> drop-off),
            // or pickup -> drop-off only when there is no rider fix.
            val rideRoute = RoutingManager.routeRide(
                rider = current?.toCoordinate(),
                pickup = pickup.toCoordinate(),
                dropoff = dropoff.toCoordinate()
            )
            val points = rideRoute.points

            // If the rider edited a location while the request was running, the
            // result belongs to the old locations and must not be displayed.
            val latest = RideSessionRepository.session.value
            if (latest.pickup != pickup || latest.dropoff != dropoff) {
                RideSessionRepository.setMessage(
                    "Locations changed while calculating. Tap Calculate again for the new route."
                )
                return@withContext
            }

            RideSessionRepository.setDistances(
                pickupMeters = rideRoute.pickupMeters,
                dropoffMeters = rideRoute.dropoffMeters,
                points = points
            )
            if (locationWarning != null) {
                RideSessionRepository.update { copy(error = locationWarning) }
            }
        } catch (e: Exception) {
            RideSessionRepository.setError(context.toUserMessage(e))
        }
    }

    private fun LocationFix.toCoordinate() = Coordinate(latitude, longitude)

    private fun com.ridedistance.app.data.model.Place.toCoordinate() =
        Coordinate(latitude, longitude)
}
