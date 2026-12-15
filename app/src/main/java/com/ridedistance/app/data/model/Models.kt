package com.ridedistance.app.data.model

/** A geocoded place. Coordinates are always WGS84 latitude/longitude. */
data class Place(
    val id: String = "",
    val name: String,
    val address: String,
    val latitude: Double,
    val longitude: Double
) {
    val displayName: String get() = if (name.isBlank()) address else name
    val subtitle: String get() = if (address == name || address.isBlank()) "" else address
}

/** One-off GPS fix. Never use this continuously. */
data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float?,
    val timestampMillis: Long,
    val source: String
)

data class Coordinate(val latitude: Double, val longitude: Double)

data class RouteResult(
    val distanceMeters: Double,
    val points: List<Coordinate> = emptyList()
)

data class OcrResult(
    val allText: List<String>,
    val candidates: List<String>,
    val pickupGuess: String?,
    val dropoffGuess: String?,
    val confidenceNote: String?,
    /** True when both guesses came from explicit pickup/drop-off labels. */
    val labelledPair: Boolean = false
)

enum class DistanceFormat { KM, METERS }

enum class MapTarget { PICKUP, DROPOFF }
