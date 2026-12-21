package com.ridedistance.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The last ride read from the inDrive offer screen by auto-detect.
 * In-memory only: addresses are never stored or sent anywhere.
 */
data class RideSession(
    val pickupLabel: String? = null,
    val dropoffLabel: String? = null,
    val pickupDistanceMeters: Double? = null,
    val dropoffDistanceMeters: Double? = null,
    val totalDistanceMeters: Double? = null,
    /** Fare in whole rupees as read from the inDrive offer screen. */
    val farePkr: Int? = null,
    /** Saved preferred area matched in the drop-off, if any. */
    val preferredAreaMatch: String? = null,
    val message: String? = null,
    val error: String? = null
)

object RideSessionRepository {
    private val _session = MutableStateFlow(RideSession())
    val session: StateFlow<RideSession> = _session.asStateFlow()

    /**
     * Applies an auto-detected ride. Distances are inDrive's own
     * on-screen numbers; a missing leg stays null rather than being
     * guessed. Total is pickup + ride whenever both legs are known.
     */
    fun setAutoDetected(
        pickupLabel: String?,
        dropoffLabel: String?,
        pickupMeters: Double?,
        dropoffMeters: Double?,
        farePkr: Int? = null,
        preferredAreaMatch: String? = null,
        message: String
    ) {
        _session.value = RideSession(
            pickupLabel = pickupLabel,
            dropoffLabel = dropoffLabel,
            pickupDistanceMeters = pickupMeters,
            dropoffDistanceMeters = dropoffMeters,
            totalDistanceMeters = if (pickupMeters != null && dropoffMeters != null) {
                pickupMeters + dropoffMeters
            } else {
                null
            },
            farePkr = farePkr,
            preferredAreaMatch = preferredAreaMatch,
            message = message
        )
    }

    fun setError(message: String?) {
        _session.update { current ->
            if (message == null) {
                current.copy(error = null)
            } else {
                // Clear stale numbers so an old result is never shown
                // next to an error.
                RideSession(error = message)
            }
        }
    }

    fun setMessage(message: String?) {
        _session.update { it.copy(message = message, error = null) }
    }

    fun clearRide() {
        _session.value = RideSession()
    }
}
