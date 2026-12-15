package com.ridedistance.app.location

import android.content.Context
import android.location.LocationManager as SystemLocationManager
import android.os.Build
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.ridedistance.app.data.model.LocationFix
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.FormatUtils
import com.ridedistance.app.utils.PermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

sealed interface LocationResult {
    data class Success(val fix: LocationFix) : LocationResult
    data class Failure(val message: String) : LocationResult
}

/** One-shot location only. No continuous tracking and no background polling. */
object AppLocationManager {
    suspend fun currentFix(context: Context): LocationResult = withContext(Dispatchers.IO) {
        if (!PermissionHelper.hasLocationPermission(context)) {
            return@withContext LocationResult.Failure(ErrorMessages.LOCATION_DENIED)
        }

        @Suppress("DEPRECATION")
        val systemManager = context.getSystemService(Context.LOCATION_SERVICE) as? SystemLocationManager
        if (systemManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            !systemManager.isLocationEnabled
        ) {
            return@withContext LocationResult.Failure(ErrorMessages.GPS_DISABLED)
        }

        val client = LocationServices.getFusedLocationProviderClient(context.applicationContext)
        val token = CancellationTokenSource()
        try {
            val location = withTimeout(12_000L) {
                client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, token.token).await()
            }
            if (location != null) {
                return@withContext LocationResult.Success(location.toFix("GPS"))
            }
            val last = withTimeout(5_000L) { client.lastLocation.await() }
            if (last != null) {
                return@withContext LocationResult.Success(locationToFix(last, "last known"))
            }
            LocationResult.Failure("Could not get a location fix. Select pickup manually on the map.")
        } catch (_: TimeoutCancellationException) {
            val last = try {
                withTimeout(4_000L) { client.lastLocation.await() }
            } catch (_: Exception) {
                null
            }
            if (last != null) {
                LocationResult.Success(locationToFix(last, "last known"))
            } else {
                LocationResult.Failure("Could not get a location fix. Select pickup manually on the map.")
            }
        } catch (e: SecurityException) {
            LocationResult.Failure(ErrorMessages.LOCATION_DENIED)
        } catch (e: Exception) {
            LocationResult.Failure("Location request failed: ${e.message ?: "unknown error"}")
        } finally {
            token.cancel()
        }
    }

    fun isFresh(fix: LocationFix, maxAgeMs: Long = 5 * 60_000L): Boolean =
        System.currentTimeMillis() - fix.timestampMillis <= maxAgeMs &&
            (fix.accuracyMeters == null || fix.accuracyMeters <= 80f)

    fun describe(fix: LocationFix): String =
        "Location ${FormatUtils.formatLocationAge(fix.timestampMillis)}, ${FormatUtils.formatAccuracy(fix.accuracyMeters)}"

    private fun android.location.Location.toFix(source: String) = locationToFix(this, source)

    private fun locationToFix(location: android.location.Location, source: String) = LocationFix(
        latitude = location.latitude,
        longitude = location.longitude,
        accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
        timestampMillis = if (location.time > 0) location.time else System.currentTimeMillis(),
        source = source
    )
}
