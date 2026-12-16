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
}
