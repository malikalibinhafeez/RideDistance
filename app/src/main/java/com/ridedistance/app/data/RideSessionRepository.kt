package com.ridedistance.app.data

import android.content.Context
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.LocationFix
import com.ridedistance.app.data.model.OcrResult
import com.ridedistance.app.data.model.Place
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class RideSession(
    val pickup: Place? = null,
    val dropoff: Place? = null,
    val rider: LocationFix? = null,
    val pickupDistanceMeters: Double? = null,
    val dropoffDistanceMeters: Double? = null,
    val totalDistanceMeters: Double? = null,
    val routePoints: List<Coordinate> = emptyList(),
    val isCalculating: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val demoMode: Boolean = false
)

object RideSessionRepository {
    private val _session = MutableStateFlow(RideSession())
    val session: StateFlow<RideSession> = _session.asStateFlow()

    private val _pendingOcr = MutableStateFlow<OcrResult?>(null)
    val pendingOcr: StateFlow<OcrResult?> = _pendingOcr.asStateFlow()

    fun init(context: Context) {
        // Kept for symmetry with SettingsRepository; session state is in memory only
        // so no ride details are persisted.
        @Suppress("UNUSED_VARIABLE") val appContext = context.applicationContext
    }

    fun update(block: RideSession.() -> RideSession) = _session.update(block)

    fun setPickup(place: Place?) = update {
        copy(
            pickup = place,
            pickupDistanceMeters = null,
            dropoffDistanceMeters = null,
            totalDistanceMeters = null,
            routePoints = emptyList(),
            demoMode = place.isDemo && dropoff.isDemo,
            error = null,
            message = null
        )
    }

    fun setDropoff(place: Place?) = update {
        copy(
            dropoff = place,
            pickupDistanceMeters = null,
            dropoffDistanceMeters = null,
            totalDistanceMeters = null,
            routePoints = emptyList(),
            demoMode = place.isDemo && pickup.isDemo,
            error = null,
            message = null
        )
    }

    fun setRider(fix: LocationFix?) = update {
        copy(
            rider = fix,
            pickupDistanceMeters = null,
            totalDistanceMeters = null,
            routePoints = emptyList()
        )
    }

    fun setOcr(result: OcrResult?) {
        _pendingOcr.value = result
    }

    fun setCalculating(active: Boolean) = update { copy(isCalculating = active) }

    fun setDistances(pickupMeters: Double?, dropoffMeters: Double?, points: List<Coordinate>) = update {
        copy(
            pickupDistanceMeters = pickupMeters,
            dropoffDistanceMeters = dropoffMeters,
            totalDistanceMeters = listOfNotNull(pickupMeters, dropoffMeters).sum().takeIf {
                pickupMeters != null && dropoffMeters != null
            },
            routePoints = points,
            isCalculating = false,
            error = null,
            message = "Calculated road distance. Confirm with the rider before quoting a fare."
        )
    }

    fun setError(message: String?) = update { copy(error = message, isCalculating = false) }
    fun setMessage(message: String?) = update { copy(message = message) }

    fun setDemoMode(enabled: Boolean) = update {
        copy(
            demoMode = enabled,
            pickupDistanceMeters = null,
            dropoffDistanceMeters = null,
            totalDistanceMeters = null,
            routePoints = emptyList(),
            error = null,
            message = if (enabled) "DEMO MODE — sample locations only. Not a real ride." else null
        )
    }

    fun clearRide() = update {
        copy(
            pickup = null,
            dropoff = null,
            rider = null,
            pickupDistanceMeters = null,
            dropoffDistanceMeters = null,
            totalDistanceMeters = null,
            routePoints = emptyList(),
            demoMode = false,
            error = null,
            message = null,
            isCalculating = false
        )
    }
}

private val Place?.isDemo: Boolean
    get() = this?.id?.startsWith("demo-") == true
