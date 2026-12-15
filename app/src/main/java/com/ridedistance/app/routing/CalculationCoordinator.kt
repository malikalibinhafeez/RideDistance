package com.ridedistance.app.routing

import android.content.Context
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.LocationFix
import com.ridedistance.app.data.model.RouteResult
import com.ridedistance.app.location.AppLocationManager
import com.ridedistance.app.location.LocationResult
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.PermissionHelper
import com.ridedistance.app.utils.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

object CalculationCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generation = AtomicLong(0L)
    @Volatile
    private var activeJob: Job? = null

    /** Fire-and-forget entry point used by both Compose UI and the overlay service. */
    fun calculate(context: Context) {
        val runId = generation.incrementAndGet()
        activeJob?.cancel()
        RideSessionRepository.setCalculating(true)
        val appContext = context.applicationContext
        activeJob = scope.launch {
            try {
                runCalculation(appContext)
            } finally {
                if (generation.get() == runId) {
                    RideSessionRepository.setCalculating(false)
                }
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

            val riderPoint = current
            // One request for rider → pickup → drop-off. When GPS is missing,
            // only pickup → drop-off is requested.
            val combined = riderPoint?.let { rider ->
                RoutingManager.routeThrough(
                    listOf(rider.toCoordinate(), pickup.toCoordinate(), dropoff.toCoordinate())
                )
            }
            val toPickup = combined?.let { RouteResult(it.legs[0].distanceMeters) }
            val toDropoff = combined?.let {
                RouteResult(it.legs[1].distanceMeters, it.points)
            } ?: RoutingManager.route(pickup.toCoordinate(), dropoff.toCoordinate())
            val points = combined?.points ?: toDropoff.points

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
                pickupMeters = toPickup?.distanceMeters,
                dropoffMeters = toDropoff.distanceMeters,
                points = points
            )
            if (locationWarning != null) {
                RideSessionRepository.update { copy(error = locationWarning) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RideSessionRepository.setError(context.toUserMessage(e))
        }
    }

    internal fun mergeRoutePoints(first: List<Coordinate>, second: List<Coordinate>): List<Coordinate> {
        if (first.isEmpty()) return second
        if (second.isEmpty()) return first
        return if (first.last() == second.first()) first + second.drop(1) else first + second
    }

    private fun LocationFix.toCoordinate() = Coordinate(latitude, longitude)

    private fun com.ridedistance.app.data.model.Place.toCoordinate() =
        Coordinate(latitude, longitude)
}
