package com.ridedistance.app.routing

import com.google.gson.annotations.SerializedName
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.RouteResult
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.NetworkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.Locale

private interface OsrmApi {
    @GET("route/v1/driving/{coords}")
    suspend fun route(
        @Path("coords", encoded = true) coords: String,
        @Query("overview") overview: String = "full",
        @Query("geometries") geometries: String = "geojson",
        @Query("alternatives") alternatives: String = "false",
        @Query("steps") steps: String = "false"
    ): OsrmResponse
}

data class OsrmResponse(
    @SerializedName("code") val code: String? = null,
    @SerializedName("message") val message: String? = null,
    @SerializedName("routes") val routes: List<OsrmRoute>? = null
)

data class OsrmRoute(
    @SerializedName("distance") val distance: Double? = null,
    @SerializedName("legs") val legs: List<OsrmLeg>? = null,
    @SerializedName("geometry") val geometry: OsrmGeometry? = null
)

data class OsrmLeg(
    @SerializedName("distance") val distance: Double? = null
)

data class OsrmGeometry(
    @SerializedName("coordinates") val coordinates: List<List<Double>>? = null
)

/** Both legs of a ride from a single OSRM request. */
data class RideRoute(
    val pickupMeters: Double?,
    val dropoffMeters: Double,
    val points: List<Coordinate>
)

/**
 * Thin, replaceable routing abstraction. The current provider is the public OSRM
 * driving profile; a future motorcycle-specific provider only needs to implement
 * the same contract.
 */
object RoutingManager {
    private val cache = mutableMapOf<String, OsrmApi>()

    // The public OSRM demo server asks for reasonable use (~1 request/second).
    // Calls are serialized and spaced at least 1.1 s apart, start to start.
    private val requestMutex = Mutex()
    private var lastRequestStartedAtMs = 0L

    private fun api(base: String): OsrmApi = cache.getOrPut(base) {
        Retrofit.Builder()
            .baseUrl(base)
            .client(NetworkUtils.client())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(OsrmApi::class.java)
    }

    suspend fun route(from: Coordinate, to: Coordinate): RouteResult {
        val ride = routeRide(rider = null, pickup = from, dropoff = to)
        return RouteResult(distanceMeters = ride.dropoffMeters, points = ride.points)
    }

    /**
     * One request for the whole ride: rider -> pickup -> drop-off as three
     * coordinates, with each leg's distance read from `legs[]`. Without a
     * rider fix this is the plain pickup -> drop-off request. Either way a
     * calculation costs a single OSRM call instead of two back-to-back ones.
     */
    suspend fun routeRide(
        rider: Coordinate?,
        pickup: Coordinate,
        dropoff: Coordinate
    ): RideRoute = withContext(Dispatchers.IO) {
        rider?.let { validate(it) }
        validate(pickup)
        validate(dropoff)

        val coords = listOfNotNull(rider, pickup, dropoff).joinToString(";") { point ->
            String.format(Locale.US, "%.6f,%.6f", point.longitude, point.latitude)
        }
        // Snapshot the base URL once so a settings change mid-calculation
        // cannot split the ride across two servers.
        val base = SettingsRepository.getRoutingBaseUrl()
        val route = requestRoute(base, coords)

        val points = route.geometry?.coordinates?.mapNotNull { pair ->
            if (pair.size >= 2) Coordinate(pair[1], pair[0]) else null
        }.orEmpty()

        if (rider == null) {
            RideRoute(
                pickupMeters = null,
                dropoffMeters = checkedMeters(route.distance),
                points = points
            )
        } else {
            val legs = route.legs
            if (legs == null || legs.size < 2) throw RoutingException(ErrorMessages.NO_ROUTE)
            RideRoute(
                pickupMeters = checkedMeters(legs[0].distance),
                dropoffMeters = checkedMeters(legs[1].distance),
                points = points
            )
        }
    }

    private suspend fun requestRoute(base: String, coords: String): OsrmRoute =
        requestMutex.withLock {
            val nowMs = System.nanoTime() / 1_000_000L
            val elapsedMs = nowMs - lastRequestStartedAtMs
            if (lastRequestStartedAtMs != 0L && elapsedMs < MIN_REQUEST_INTERVAL_MS) {
                delay(MIN_REQUEST_INTERVAL_MS - elapsedMs)
            }
            lastRequestStartedAtMs = System.nanoTime() / 1_000_000L
            val response = try {
                api(base).route(coords = coords)
            } catch (e: HttpException) {
                // OSRM reports NoRoute/NoSegment/etc. as HTTP 400 with a JSON
                // body; Retrofit throws before the body can be read normally.
                throw RoutingException(osrmErrorMessage(e))
            }
            if (response.code != null && response.code != "Ok") {
                throw RoutingException(osrmCodeMessage(response.code))
            }
            response.routes?.firstOrNull()
                ?: throw RoutingException(ErrorMessages.NO_ROUTE)
        }

    private fun osrmErrorMessage(error: HttpException): String = when (error.code()) {
        429 -> ErrorMessages.ROUTING_RATE_LIMITED
        403 -> ErrorMessages.ROUTING_UNAVAILABLE
        else -> {
            val bodyCode = try {
                val body = error.response()?.errorBody()?.string()
                if (body.isNullOrBlank()) null else JSONObject(body).optString("code")
            } catch (_: Exception) {
                null
            }
            if (bodyCode.isNullOrBlank()) {
                ErrorMessages.ROUTING_UNAVAILABLE
            } else {
                osrmCodeMessage(bodyCode)
            }
        }
    }

    private fun osrmCodeMessage(code: String): String = when (code) {
        "NoRoute" -> ErrorMessages.NO_ROUTE
        "NoSegment" -> ErrorMessages.ROUTE_NO_SEGMENT
        "InvalidQuery", "InvalidValue", "InvalidOptions", "InvalidUrl" ->
            ErrorMessages.INVALID_COORDINATES
        "TooBig" -> "This route is too long for the routing service. No distance was calculated."
        else -> ErrorMessages.ROUTING_UNAVAILABLE
    }

    private fun checkedMeters(meters: Double?): Double {
        // A 0 m leg is legitimate (rider already at the pickup point).
        if (meters == null || meters < 0.0 || !meters.isFinite()) {
            throw RoutingException(ErrorMessages.NO_ROUTE)
        }
        return meters
    }

    private fun validate(point: Coordinate) {
        if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) {
            throw RoutingException(ErrorMessages.INVALID_COORDINATES)
        }
    }

    private const val MIN_REQUEST_INTERVAL_MS = 1_100L

    class RoutingException(message: String) : IllegalStateException(message)
}
