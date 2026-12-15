package com.ridedistance.app.maps

import com.google.gson.annotations.SerializedName
import com.ridedistance.app.autodetect.AddressQueryVariants
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.Place
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.NetworkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.util.Locale

private interface NominatimApi {
    @GET("search")
    suspend fun search(
        @Query("q") query: String,
        @Query("format") format: String,
        @Query("limit") limit: Int,
        @Query("countrycodes") countryCodes: String,
        @Query("addressdetails") addressDetails: Int,
        @Query("accept-language") language: String,
        @Query("dedupe") dedupe: Int,
        @Query("viewbox") viewBox: String? = null,
        @Query("bounded") bounded: Int = 0
    ): List<NominatimPlace>

    @GET("reverse")
    suspend fun reverse(
        @Query("lat") lat: Double,
        @Query("lon") lon: Double,
        @Query("format") format: String,
        @Query("zoom") zoom: Int,
        @Query("accept-language") language: String
    ): NominatimPlace
}

data class NominatimPlace(
    @SerializedName("place_id") val placeId: String? = null,
    @SerializedName("display_name") val displayName: String? = null,
    @SerializedName("lat") val lat: String? = null,
    @SerializedName("lon") val lon: String? = null,
    @SerializedName("type") val type: String? = null,
    @SerializedName("category") val category: String? = null
)

/**
 * Public Nominatim usage policy: max 1 request/second across the whole app,
 * results must be cached, repeated identical queries can get the app blocked,
 * and autocomplete is forbidden (search runs on explicit submit only).
 * The mutex is therefore held for the whole request, not just the wait, so
 * requests can never overlap, and both caches are only touched under it.
 */
object GeocodingManager {
    private val rateLimit = Mutex()
    private var lastRequestStartedAtMs = 0L
    private val apiCache = mutableMapOf<String, NominatimApi>()
    private val searchCache = mutableMapOf<String, List<Place>>()
    private val reverseCache = mutableMapOf<String, Place?>()
    // Successful searchBest resolutions by normalized original address,
    // so a repeated ride screen costs no requests at all.
    private val bestCache = mutableMapOf<String, Place>()

    private fun api(base: String): NominatimApi = apiCache.getOrPut(base) {
        Retrofit.Builder()
            .baseUrl(base)
            .client(NetworkUtils.client())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(NominatimApi::class.java)
    }

    /** Call only while holding [rateLimit]. Spaces request starts >= 1.1 s. */
    private suspend fun waitForRateLimitLocked() {
        val elapsedMs = System.nanoTime() / 1_000_000L - lastRequestStartedAtMs
        if (lastRequestStartedAtMs != 0L && elapsedMs < MIN_REQUEST_INTERVAL_MS) {
            delay(MIN_REQUEST_INTERVAL_MS - elapsedMs)
        }
        lastRequestStartedAtMs = System.nanoTime() / 1_000_000L
    }

    /**
     * [near] optionally biases results toward the rider (Nominatim
     * viewbox, unbounded): "Liberty Market" should resolve to the one in
     * the rider's city, not another city's. Used by auto-detect, which
     * takes the first result without asking.
     */
    suspend fun search(query: String, limit: Int = 5, near: Coordinate? = null): List<Place> =
        withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 3) return@withContext emptyList()
        val cappedLimit = limit.coerceIn(1, 10)
        val base = SettingsRepository.getGeocodingBaseUrl()
        val viewBox = near?.let { center ->
            // ~55 km box around the rider; bounded=0 keeps it a bias,
            // not a hard filter, so a drop-off in the next city still
            // resolves.
            val d = 0.5
            String.format(
                Locale.US, "%.5f,%.5f,%.5f,%.5f",
                center.longitude - d, center.latitude + d,
                center.longitude + d, center.latitude - d
            )
        }
        val cacheKey = base + "|" + cappedLimit + "|" + (viewBox ?: "") + "|" +
            clean.lowercase(Locale.US).replace(Regex("\\s+"), " ")
        rateLimit.withLock {
            searchCache[cacheKey]?.let { return@withLock it }
            waitForRateLimitLocked()
            val response = try {
                api(base).search(
                    query = clean,
                    format = "jsonv2",
                    limit = cappedLimit,
                    countryCodes = "pk",
                    addressDetails = 0,
                    language = "en",
                    dedupe = 1,
                    viewBox = viewBox
                )
            } catch (e: HttpException) {
                throw GeocodingException(httpErrorMessage(e))
            }
            val places = response.mapNotNull { it.toPlace() }
            if (searchCache.size >= MAX_CACHE_ENTRIES) searchCache.clear()
            searchCache[cacheKey] = places
            places
        }
    }

    /**
     * Resolves one address the way auto-detect needs: tries the query
     * variants from [AddressQueryVariants] in order (original, cleaned,
     * shortened) through the same throttled/cached [search] path,
     * stopping at the first variant with a usable result. When [near]
     * is known, the nearest result wins and anything implausibly far
     * (>60 km) is rejected rather than trusted — a same-named place in
     * another city is a wrong answer, not a fallback. Returns null
     * when nothing resolves; the caller decides what to show then.
     */
    suspend fun searchBest(query: String, near: Coordinate? = null): Place? {
        val cacheKey = query.lowercase(Locale.US).replace(Regex("\\s+"), " ").trim() +
            "|" + (near?.let {
                String.format(Locale.US, "%.1f,%.1f", it.latitude, it.longitude)
            } ?: "")
        synchronized(bestCache) { bestCache[cacheKey]?.let { return it } }

        for (variant in AddressQueryVariants.generate(query)) {
            val results = try {
                search(variant, limit = 5, near = near)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Rate-limited/blocked/offline: more variants would only
                // make it worse. Give up on this address for now.
                return null
            }
            val usable = if (near == null) {
                results
            } else {
                results.filter { distanceMeters(near, it) <= MAX_NEAR_METERS }
            }
            val best = if (near == null) {
                usable.firstOrNull()
            } else {
                usable.minByOrNull { distanceMeters(near, it) }
            }
            if (best != null) {
                synchronized(bestCache) {
                    if (bestCache.size >= MAX_CACHE_ENTRIES) bestCache.clear()
                    bestCache[cacheKey] = best
                }
                return best
            }
        }
        return null
    }

    private fun distanceMeters(from: Coordinate, place: Place): Double {
        val earthRadius = 6_371_000.0
        val dLat = Math.toRadians(place.latitude - from.latitude)
        val dLon = Math.toRadians(place.longitude - from.longitude)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(from.latitude)) *
            Math.cos(Math.toRadians(place.latitude)) *
            Math.sin(dLon / 2) * Math.sin(dLon / 2)
        return 2 * earthRadius * Math.asin(Math.sqrt(a))
    }

    suspend fun reverse(point: Coordinate): Place? = withContext(Dispatchers.IO) {
        val base = SettingsRepository.getGeocodingBaseUrl()
        // ~1 m rounding: repeat taps on the same spot reuse the cached name.
        val cacheKey = base + "|" + String.format(
            Locale.US, "%.5f,%.5f", point.latitude, point.longitude
        )
        rateLimit.withLock {
            if (reverseCache.containsKey(cacheKey)) return@withLock reverseCache[cacheKey]
            waitForRateLimitLocked()
            val place = try {
                api(base).reverse(
                    lat = point.latitude,
                    lon = point.longitude,
                    format = "jsonv2",
                    zoom = 18,
                    language = "en"
                ).toPlace()
            } catch (e: HttpException) {
                // Nominatim answers 404 when no address exists at the point;
                // that is a normal "no name" result, not a failure.
                if (e.code() == 404) null else throw GeocodingException(httpErrorMessage(e))
            }
            if (reverseCache.size >= MAX_CACHE_ENTRIES) reverseCache.clear()
            reverseCache[cacheKey] = place
            place
        }
    }

    private fun httpErrorMessage(error: HttpException): String = when (error.code()) {
        429 -> ErrorMessages.GEOCODING_RATE_LIMITED
        403 -> ErrorMessages.GEOCODING_BLOCKED
        else -> ErrorMessages.GEOCODING_FAILED
    }

    private fun NominatimPlace.toPlace(): Place? {
        val lat = lat?.toDoubleOrNull()
        val lon = lon?.toDoubleOrNull()
        val full = displayName?.trim().orEmpty()
        if (lat == null || lon == null || full.isEmpty()) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val parts = full.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val name = parts.firstOrNull() ?: full
        val address = if (parts.size > 1) parts.drop(1).joinToString(", ") else full
        return Place(
            id = placeId ?: "$lat,$lon",
            name = name,
            address = address,
            latitude = lat,
            longitude = lon
        )
    }

    fun searchErrorMessage(throwable: Throwable?): String = when (throwable) {
        is GeocodingException -> throwable.message ?: ErrorMessages.GEOCODING_FAILED
        is HttpException -> httpErrorMessage(throwable)
        else -> ErrorMessages.GEOCODING_FAILED
    }

    private const val MIN_REQUEST_INTERVAL_MS = 1_100L
    private const val MAX_CACHE_ENTRIES = 100
    private const val MAX_NEAR_METERS = 60_000.0

    class GeocodingException(message: String) : IllegalStateException(message)
}
