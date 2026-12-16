package com.ridedistance.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Last auto-detect attempt, for the Home debug card. Ride-distance
 * failures were invisible for a whole day of device screenshots
 * because every failure path (screenshot denied, OCR model missing,
 * bubble colour rejected, dedupe skip) looked identical from
 * outside: a blank Ride row. This records which stage failed.
 *
 * Privacy: numbers and stage names only — never addresses, never
 * screen text beyond distance tokens, in-memory only.
 */
data class DetectDiag(
    val updatedAt: String = "—",
    val stage: String = "No offer detected yet",
    val farePkr: Int? = null,
    val pickupMeters: Double? = null,
    val rideMeters: Double? = null,
    val rideSource: String = "none",
    val screenshot: String = "not attempted",
    val ocrModel: String = "unknown",
    val ocrTokens: String = "—",
    val attempts: Int = 0
)

object DetectDiagnostics {
    private val _diag = MutableStateFlow(DetectDiag())
    val diag: StateFlow<DetectDiag> = _diag.asStateFlow()

    private fun stamp(): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    fun update(transform: (DetectDiag) -> DetectDiag) {
        _diag.update { transform(it).copy(updatedAt = stamp()) }
    }

    fun resetForOffer(farePkr: Int?, pickupMeters: Double?) {
        _diag.value = DetectDiag(
            updatedAt = stamp(),
            stage = "Offer detected, ride missing from text",
            farePkr = farePkr,
            pickupMeters = pickupMeters,
            ocrModel = _diag.value.ocrModel
        )
    }
}
