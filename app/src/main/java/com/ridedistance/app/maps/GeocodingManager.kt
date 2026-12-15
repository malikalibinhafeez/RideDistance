package com.ridedistance.app.maps

import com.google.gson.annotations.SerializedName
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.Place
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.NetworkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException

private interface NominatimApi {
    @GET("search")
    suspend fun search(
        @Query("q") query: String,
        @Query("format") format: String,
        @Query("limit") limit: Int,
        @Query("countrycodes") countryCodes: String,
        @Query("addressdetails") addressDetails: Int,
        @Query("accept-language") language: String,
        @Query("dedupe") dedupe: Int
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

object GeocodingManager {
    private const val SEARCH_TTL_MS = 10 * 60 * 1000L
    private const val REVERSE_TTL_MS = 60 * 60 * 1000L
    private const val CACHE_MAX_ENTRIES = 80

    private val rateLimit = Mutex()
    private var lastRequestAt = 0L
    private val apiCache = ConcurrentHashMap<String, Api>()
    private val searchCache = ConcurrentHashMap<String, CachedPlaces>()
    private val reverseCache = ConcurrentHashMap<String, CachedPlaces>()

    private data class Api(val service: NominatimApi)
    private data class CachedPlaces(val places: List<Place>, val at: Long)

    private suspend fun api(): Api = withContext(Dispatchers.IO) {
        val base = SettingsRepository.getGeocodingBaseUrl()
        apiCache.getOrPut(base) {
            val retrofit = Retrofit.Builder()
                .baseUrl(base)
                .client(NetworkUtils.client())
                .addConverterFactory(GsonConverterFactory.create())
                .build()
            Api(retrofit.create(NominatimApi::class.java))
        }
    }

    /** Nominatim public policy: max 1 request/second, no heavy automated queries. */
    private suspend fun waitForRateLimit() = rateLimit.withLock {
        val elapsed = System.currentTimeMillis() - lastRequestAt
        if (elapsed < 1100L) {
            kotlinx.coroutines.delay(1100L - elapsed)
        }
        lastRequestAt = System.currentTimeMillis()
    }

    suspend fun search(query: String, limit: Int = 5): List<Place> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 3) return@withContext emptyList()
        val cappedLimit = limit.coerceIn(1, 10)
        val base = SettingsRepository.getGeocodingBaseUrl()
        val key = "$base|$cappedLimit|${clean.lowercase(Locale.US)}"
        fresh(searchCache, key, SEARCH_TTL_MS)?.let { return@withContext it }

        waitForRateLimit()
        val response = api().service.search(
            query = clean,
            format = "jsonv2",
            limit = cappedLimit,
            countryCodes = "pk",
            addressDetails = 0,
            language = "en",
            dedupe = 1
        )
        val places = response.mapNotNull { it.toPlace() }
        if (places.isNotEmpty()) put(searchCache, key, places, SEARCH_TTL_MS)
        places
    }

    suspend fun reverse(point: Coordinate): Place? = withContext(Dispatchers.IO) {
        val base = SettingsRepository.getGeocodingBaseUrl()
        val key = String.format(Locale.US, "%s|%.5f,%.5f", base, point.latitude, point.longitude)
        fresh(reverseCache, key, REVERSE_TTL_MS)?.let { return@withContext it.firstOrNull() }

        waitForRateLimit()
        val result = api().service.reverse(
            lat = point.latitude,
            lon = point.longitude,
            format = "jsonv2",
            zoom = 18,
            language = "en"
        )
        result.toPlace()?.also { put(reverseCache, key, listOf(it), REVERSE_TTL_MS) }
    }

    private fun fresh(
        store: ConcurrentHashMap<String, CachedPlaces>,
        key: String,
        ttlMs: Long
    ): List<Place>? {
        val cached = store[key] ?: return null
        if (System.currentTimeMillis() - cached.at > ttlMs) {
            store.remove(key)
            return null
        }
        return cached.places
    }

    private fun put(
        store: ConcurrentHashMap<String, CachedPlaces>,
        key: String,
        places: List<Place>,
        ttlMs: Long
    ) {
        if (store.size >= CACHE_MAX_ENTRIES) {
            val now = System.currentTimeMillis()
            store.entries.removeAll { now - it.value.at > ttlMs }
            if (store.size >= CACHE_MAX_ENTRIES) {
                store.keys.firstOrNull()?.let(store::remove)
            }
        }
        store[key] = CachedPlaces(places, System.currentTimeMillis())
    }

    internal fun NominatimPlace.toPlace(): Place? {
        val lat = lat?.toDoubleOrNull()
        val lon = lon?.toDoubleOrNull()
        val full = displayName?.trim().orEmpty()
        if (lat == null || lon == null || full.isEmpty()) return null
        if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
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
        is SocketTimeoutException -> "Address search timed out. Check your connection and try again."
        is SSLException -> "Secure connection failed. Check the configured geocoding URL."
        is UnknownHostException, is IOException -> "Internet unavailable. Check mobile data or Wi-Fi."
        is HttpException -> if (throwable.code() == 429) {
            "Geocoding service is busy (rate-limited). Wait a moment and try again."
        } else {
            ErrorMessages.GEOCODING_FAILED
        }
        else -> ErrorMessages.GEOCODING_FAILED
    }
}
