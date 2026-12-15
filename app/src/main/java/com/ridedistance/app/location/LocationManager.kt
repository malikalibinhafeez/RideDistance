package com.ridedistance.app.location

import android.content.Context
import android.location.LocationManager as SystemLocationManager
import android.os.Build
import android.os.SystemClock
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.ridedistance.app.data.model.LocationFix
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.FormatUtils
import com.ridedistance.app.utils.PermissionHelper
import kotlinx.coroutines.CancellationException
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
    private const val MAX_LAST_KNOWN_AGE_MS = 5 * 60_000L

    suspend fun currentFix(context: Context): LocationResult = withContext(Dispatchers.IO) {
        if (!PermissionHelper.hasLocationPermission(context)) {
            return@withContext LocationResult.Failure(ErrorMessages.LOCATION_DENIED)
        }

        val systemManager = context.getSystemService(SystemLocationManager::class.java)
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
            freshLastKnown(client)
        } catch (_: TimeoutCancellationException) {
            freshLastKnown(client)
        } catch (e: SecurityException) {
            LocationResult.Failure(ErrorMessages.LOCATION_DENIED)
        } catch (e: Exception) {
            LocationResult.Failure("Location request failed: ${e.message ?: "unknown error"}")
        } finally {
            token.cancel()
        }
    }

    fun isFresh(fix: LocationFix, maxAgeMs: Long = MAX_LAST_KNOWN_AGE_MS): Boolean {
        // A future timestamp (clock skew) is not fresh either.
        val ageMs = System.currentTimeMillis() - fix.timestampMillis
        return ageMs in 0..maxAgeMs &&
            (fix.accuracyMeters == null || fix.accuracyMeters <= 80f)
    }

    /**
     * Last-known fallback, but only when the fix is at most 5 minutes old.
     * An hours-old position would silently produce a wrong pickup distance
     * and total, so a stale fix is reported as a failure instead; callers
     * then calculate the drop-off leg only and tell the rider why.
     */
    private suspend fun freshLastKnown(client: FusedLocationProviderClient): LocationResult {
        val last = try {
            withTimeout(5_000L) { client.lastLocation.await() }
        } catch (e: CancellationException) {
            // Includes the withTimeout above expiring; only swallow that one.
            if (e is TimeoutCancellationException) null else throw e
        } catch (_: Exception) {
            null
        }
        if (last == null) {
            return LocationResult.Failure(
                "Could not get a location fix. Select pickup manually on the map."
            )
        }
        val ageMs = lastKnownAgeMs(last)
        if (ageMs !in 0..MAX_LAST_KNOWN_AGE_MS) {
            val ageText = if (last.time > 0) {
                FormatUtils.formatLocationAge(last.time)
            } else {
                "unknown age"
            }
            return LocationResult.Failure(
                "GPS fix is too old ($ageText). Select pickup manually on the map."
            )
        }
        return LocationResult.Success(locationToFix(last, "last known"))
    }

    private fun lastKnownAgeMs(location: android.location.Location): Long {
        // elapsedRealtimeNanos is monotonic and immune to wall-clock changes.
        val elapsedNanos = location.elapsedRealtimeNanos
        return if (elapsedNanos > 0L) {
            (SystemClock.elapsedRealtimeNanos() - elapsedNanos) / 1_000_000L
        } else {
            System.currentTimeMillis() - location.time
        }
    }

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
