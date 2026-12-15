package com.ridedistance.app.utils

import android.content.Context
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

fun Context.toUserMessage(throwable: Throwable?): String = when (throwable) {
    is SocketTimeoutException -> "The service took too long to respond. Check your connection and try again."
    // Safety net: raw HTTP status text (e.g. "HTTP 400 Bad Request") must
    // never reach the rider; managers map known codes to friendlier text.
    is HttpException -> "The service could not complete this request. Please try again in a few seconds."
    is UnknownHostException, is IOException -> "Internet unavailable. Check mobile data or Wi-Fi."
    is SSLException -> "Secure connection failed. Check the configured service URL."
    else -> throwable?.message?.takeIf { it.isNotBlank() } ?: "Something went wrong. Please try again."
}

object ErrorMessages {
    val GPS_DISABLED = "GPS is disabled. Enable location services, or select pickup manually on the map."
    val LOCATION_DENIED = "Location permission denied. You can still select pickup and drop-off manually."
    val OVERLAY_DENIED = "Overlay permission is required to show the floating button over inDrive."
    val CAPTURE_DENIED = "Screen capture was not authorized. No screenshot was taken. Use manual selection instead."
    val OCR_FAILED = "Could not read the screen. Please check the screenshot or select locations manually."
    val LOCATION_NOT_DETECTED = "Location not detected. Please select manually."
    val AMBIGUOUS = "Multiple matches found. Choose the correct address from the list."
    val GEOCODING_FAILED = "Address search failed. Try a shorter name such as a road, society or landmark."
    val GEOCODING_RATE_LIMITED = "Address search is busy (rate limited). Wait a few seconds and search again."
    val GEOCODING_BLOCKED = "Address search service refused the request. Try again later, or tap the map to select manually."
    val ROUTING_UNAVAILABLE = "Road routing service is unavailable. No distance was calculated."
    val ROUTING_RATE_LIMITED = "Road routing service is busy (rate limited). Wait a few seconds and calculate again."
    val NO_ROUTE = "No road route was found between these locations."
    val ROUTE_NO_SEGMENT = "One of these locations is not near a road. Move the pin closer to a road and try again."
    val INVALID_COORDINATES = "Invalid coordinates. Please select a location again."
    val STALE_GPS = "Current GPS fix is old or inaccurate. Pickup distance may be unreliable; you can set pickup manually."
    val OCR_DISABLED = "OCR is disabled in Settings. Use manual selection or enable it in Settings."
    val APP_INFO = "About RideDistance\n\n" +
        "Version 1.0.0 • Kotlin + Jetpack Compose\n" +
        "OCR: Google ML Kit, processed on your device.\n" +
        "Map: OpenStreetMap / osmdroid.\n" +
        "Routing: OSRM driving profile (not motorcycle-specific).\n" +
        "Geocoding: OpenStreetMap Nominatim or configured service.\n\n" +
        "No login, no analytics, no uploaded screenshots. Ride details stay in memory."
}
