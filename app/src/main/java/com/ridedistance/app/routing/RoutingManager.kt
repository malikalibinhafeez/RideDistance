package com.ridedistance.app.routing

import com.google.gson.annotations.SerializedName
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.RouteResult
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.NetworkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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
    @SerializedName("geometry") val geometry: OsrmGeometry? = null
)

data class OsrmGeometry(
    @SerializedName("coordinates") val coordinates: List<List<Double>>? = null
)

/**
 * Thin, replaceable routing abstraction. The current provider is the public OSRM
 * driving profile; a future motorcycle-specific provider only needs to implement
 * the same `route(from, to)` contract.
 */
object RoutingManager {
    private val cache = ConcurrentHashMap<String, OsrmApi>()

    private suspend fun api(): OsrmApi = withContext(Dispatchers.IO) {
        val base = SettingsRepository.getRoutingBaseUrl()
        cache.getOrPut(base) {
            Retrofit.Builder()
                .baseUrl(base)
                .client(NetworkUtils.client())
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(OsrmApi::class.java)
        }
    }

    suspend fun route(from: Coordinate, to: Coordinate): RouteResult = withContext(Dispatchers.IO) {
        validate(from)
        validate(to)
        if (from.latitude == to.latitude && from.longitude == to.longitude) {
            return@withContext RouteResult(distanceMeters = 0.0, points = listOf(from))
        }

        val coords = String.format(
            Locale.US, "%.6f,%.6f;%.6f,%.6f",
            from.longitude, from.latitude, to.longitude, to.latitude
        )
        val response = api().route(coords = coords)
        val route = response.routes?.firstOrNull()
            ?: throw RoutingException(
                response.message?.takeIf { it.isNotBlank() } ?: ErrorMessages.NO_ROUTE
            )
        val meters = route.distance ?: throw RoutingException(ErrorMessages.NO_ROUTE)
        if (meters < 0.0 || meters.isNaN() || meters.isInfinite()) {
            throw RoutingException(ErrorMessages.INVALID_COORDINATES)
        }

        val points = route.geometry?.coordinates?.mapNotNull { pair ->
            if (pair.size >= 2) Coordinate(pair[1], pair[0]) else null
        }.orEmpty()

        RouteResult(distanceMeters = meters, points = points)
    }

    internal fun validate(point: Coordinate) {
        if (point.latitude.isNaN() || point.longitude.isNaN() ||
            point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0
        ) {
            throw RoutingException(ErrorMessages.INVALID_COORDINATES)
        }
    }

    class RoutingException(message: String) : IllegalStateException(message)
}
