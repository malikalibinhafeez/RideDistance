package com.ridedistance.app.utils

import com.ridedistance.app.data.model.DistanceFormat
import java.util.Locale
import kotlin.math.roundToInt

object FormatUtils {
    fun formatDistance(meters: Double?, format: DistanceFormat): String {
        if (meters == null || meters.isNaN() || meters.isInfinite()) return "—"
        return if (format == DistanceFormat.METERS || meters < 1000) {
            String.format(Locale.US, "%d meters", meters.roundToInt())
        } else {
            String.format(Locale.US, "%.2f KM", meters / 1000.0)
        }
    }

    fun formatAccuracy(accuracyMeters: Float?): String = when {
        accuracyMeters == null -> "accuracy unknown"
        accuracyMeters < 20f -> "accuracy ±${accuracyMeters.roundToInt()} m"
        else -> "accuracy ±${accuracyMeters.roundToInt()} m (poor)"
    }

    fun formatLocationAge(timestampMillis: Long): String {
        val ageMinutes = ((System.currentTimeMillis() - timestampMillis) / 60_000).coerceAtLeast(0)
        return if (ageMinutes < 1) "just now" else "$ageMinutes min ago"
    }
}
