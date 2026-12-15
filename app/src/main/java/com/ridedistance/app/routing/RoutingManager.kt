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
        @Query("overview") overview: String = "simplified",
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
    @SerializedName("geometry") val geometry: OsrmGeometry? = null,
    @SerializedName("legs") val legs: List<OsrmLeg>? = null
)

data class OsrmLeg(
    @SerializedName("distance") val distance: Double? = null
)

data class OsrmGeometry(
    @SerializedName("coordinates") val coordinates: List<List<Double>>? = null
)

/** One leg of a combined route request. Value is road metres reported by OSRM. */
data class LegRoute(val distanceMeters: Double)

/** Result of a route through two or more points, fetched in one request. */
data class MultiLegRoute(val legs: List<LegRoute>, val points: List<Coordinate>)

/**
 * Thin, replaceable routing abstraction. The current provider is the public OSRM
 * driving profile; a future motorcycle-specific provider only needs to implement
 * the same `route(from, to)` contract.
 */
object RoutingManager {
    private const val CACHE_TTL_MS = 10 * 60 * 1000L
    private const val CACHE_MAX_ENTRIES = 64

    private val apiCache = ConcurrentHashMap<String, OsrmApi>()
    private val routeCache = ConcurrentHashMap<String, CachedRoute>()

    private data class CachedRoute(val route: MultiLegRoute, val at: Long)

    private suspend fun api(): OsrmApi = withContext(Dispatchers.IO) {
        val base = SettingsRepository.getRoutingBaseUrl()
        apiCache.getOrPut(base) {
            Retrofit.Builder()
                .baseUrl(base)
                .client(NetworkUtils.client())
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(OsrmApi::class.java)
        }
    }

    suspend fun route(from: Coordinate, to: Coordinate): RouteResult = withContext(Dispatchers.IO) {
        val multi = routeThrough(listOf(from, to))
        RouteResult(multi.legs.single().distanceMeters, multi.points)
    }

    /**
     * Fetch rider → pickup → drop-off in one OSRM request instead of two, which
     * halves the mobile data used per calculation. Identical coordinates are
     * served from a short-lived in-memory cache, so recalculating a ride does
     * not touch the network again.
     */
    suspend fun routeThrough(points: List<Coordinate>): MultiLegRoute = withContext(Dispatchers.IO) {
        require(points.size >= 2) { "At least two points are required" }
        points.forEach(::validate)
        if (points.distinct().size == 1) {
            return@withContext MultiLegRoute(
                legs = List(points.size - 1) { LegRoute(0.0) },
                points = listOf(points.first())
            )
        }

        val base = SettingsRepository.getRoutingBaseUrl()
        val key = base + "|" + points.joinToString(";") { point ->
            String.format(Locale.US, "%.5f,%.5f", point.latitude, point.longitude)
        }
        freshCached(key)?.let { return@withContext it }

        val coords = points.joinToString(";") { point ->
            String.format(Locale.US, "%.6f,%.6f", point.longitude, point.latitude)
        }
        val response = api().route(coords = coords)
        val route = response.routes?.firstOrNull()
            ?: throw RoutingException(
                response.message?.takeIf { it.isNotBlank() } ?: ErrorMessages.NO_ROUTE
            )

        val expectedLegs = points.size - 1
        val result = if (route.legs?.size == expectedLegs) {
            val distances = route.legs.orEmpty().map { leg ->
                validMeters(leg.distance)
            }
            MultiLegRoute(distances.map(::LegRoute), route.geometry.toCoordinates())
        } else if (expectedLegs == 1) {
            // Some proxies omit legs; for a single leg the total is enough.
            MultiLegRoute(listOf(LegRoute(validMeters(route.distance))), route.geometry.toCoordinates())
        } else {
            throw RoutingException(ErrorMessages.NO_ROUTE)
        }

        putCached(key, result)
        result
    }

    private fun validMeters(value: Double?): Double {
        val meters = value ?: throw RoutingException(ErrorMessages.NO_ROUTE)
        if (meters < 0.0 || meters.isNaN() || meters.isInfinite()) {
            throw RoutingException(ErrorMessages.INVALID_COORDINATES)
        }
        return meters
    }

    private fun OsrmGeometry?.toCoordinates(): List<Coordinate> =
        this?.coordinates?.mapNotNull { pair ->
            if (pair.size >= 2) Coordinate(pair[1], pair[0]) else null
        }.orEmpty()

    private fun freshCached(key: String): MultiLegRoute? {
        val cached = routeCache[key] ?: return null
        if (System.currentTimeMillis() - cached.at > CACHE_TTL_MS) {
            routeCache.remove(key)
            return null
        }
        return cached.route
    }

    private fun putCached(key: String, route: MultiLegRoute) {
        if (routeCache.size >= CACHE_MAX_ENTRIES) {
            val now = System.currentTimeMillis()
            routeCache.entries.removeAll { now - it.value.at > CACHE_TTL_MS }
            if (routeCache.size >= CACHE_MAX_ENTRIES) {
                routeCache.keys.firstOrNull()?.let(routeCache::remove)
            }
        }
        routeCache[key] = CachedRoute(route, System.currentTimeMillis())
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
