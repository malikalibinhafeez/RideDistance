package com.ridedistance.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ridedistance.app.data.model.DistanceFormat
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private val Context.rideDataStore: DataStore<Preferences> by preferencesDataStore(name = "ride_distance_prefs")

object SettingsRepository {
    const val DEFAULT_ROUTING_URL = "https://router.project-osrm.org/"
    const val DEFAULT_GEOCODING_URL = "https://nominatim.openstreetmap.org/"

    // Ranges match the SettingsScreen sliders; values are clamped to these
    // on both read and write so a corrupt/out-of-range stored value can
    // never reach the UI (e.g. a Slider value outside its range crashes).
    const val MIN_ZOOM = 12f
    const val MAX_ZOOM = 18f
    const val DEFAULT_ZOOM = 15f
    const val MIN_ALPHA = 0.5f
    const val MAX_ALPHA = 1f
    const val DEFAULT_ALPHA = 0.94f
    const val MIN_BUBBLE_SIZE_DP = 48f
    const val MAX_BUBBLE_SIZE_DP = 80f
    const val DEFAULT_BUBBLE_SIZE_DP = 56f

    private val KEY_DISTANCE_FORMAT = stringPreferencesKey("distance_format")
    private val KEY_DEFAULT_ZOOM = floatPreferencesKey("default_map_zoom")
    private val KEY_OVERLAY_ALPHA = floatPreferencesKey("overlay_alpha")
    private val KEY_BUBBLE_SIZE = floatPreferencesKey("bubble_size_dp")
    private val KEY_OCR_ENABLED = booleanPreferencesKey("ocr_enabled")
    private val KEY_GPS_ENABLED = booleanPreferencesKey("gps_enabled")
    private val KEY_ROUTING_URL = stringPreferencesKey("routing_base_url")
    private val KEY_GEOCODING_URL = stringPreferencesKey("geocoding_base_url")
    private val KEY_LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
    private val KEY_CACHED_REMOTE_CONFIG = stringPreferencesKey("cached_remote_config")
    private val KEY_DISMISSED_ANNOUNCEMENT = stringPreferencesKey("dismissed_announcement")

    @Volatile
    private var store: DataStore<Preferences>? = null

    fun init(context: Context) {
        if (store == null) store = context.applicationContext.rideDataStore
    }

    private fun requireStore(): DataStore<Preferences> =
        store ?: error("SettingsRepository is not initialized")

    /**
     * A corrupt/unreadable DataStore file surfaces as IOException (including
     * CorruptionException) on the data flow. Fall back to defaults instead
     * of crashing every collector; other errors still propagate.
     */
    private fun preferences(): Flow<Preferences> = requireStore().data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    private fun sanitize(value: Float, fallback: Float, min: Float, max: Float): Float =
        if (value.isNaN() || value.isInfinite()) fallback else value.coerceIn(min, max)

    fun distanceFormat(): Flow<DistanceFormat> = preferences().map { prefs ->
        if (prefs[KEY_DISTANCE_FORMAT] == "meters") DistanceFormat.METERS else DistanceFormat.KM
    }.flowOn(Dispatchers.IO)

    fun defaultZoom(): Flow<Float> = preferences().map { prefs ->
        sanitize(prefs[KEY_DEFAULT_ZOOM] ?: DEFAULT_ZOOM, DEFAULT_ZOOM, MIN_ZOOM, MAX_ZOOM)
    }.flowOn(Dispatchers.IO)

    fun overlayAlpha(): Flow<Float> = preferences().map { prefs ->
        sanitize(prefs[KEY_OVERLAY_ALPHA] ?: DEFAULT_ALPHA, DEFAULT_ALPHA, MIN_ALPHA, MAX_ALPHA)
    }.flowOn(Dispatchers.IO)

    fun bubbleSizeDp(): Flow<Float> = preferences().map { prefs ->
        sanitize(
            prefs[KEY_BUBBLE_SIZE] ?: DEFAULT_BUBBLE_SIZE_DP,
            DEFAULT_BUBBLE_SIZE_DP, MIN_BUBBLE_SIZE_DP, MAX_BUBBLE_SIZE_DP
        )
    }.flowOn(Dispatchers.IO)

    fun ocrEnabled(): Flow<Boolean> = preferences().map { prefs ->
        prefs[KEY_OCR_ENABLED] ?: true
    }.flowOn(Dispatchers.IO)

    fun gpsEnabled(): Flow<Boolean> = preferences().map { prefs ->
        prefs[KEY_GPS_ENABLED] ?: true
    }.flowOn(Dispatchers.IO)

    fun routingBaseUrl(): Flow<String> = preferences().map { prefs ->
        // Re-validate on read so a value stored by an older build (e.g.
        // plain http) cannot reach Retrofit.
        prefs[KEY_ROUTING_URL]?.let { validateServiceUrl(it) } ?: DEFAULT_ROUTING_URL
    }.flowOn(Dispatchers.IO)

    fun geocodingBaseUrl(): Flow<String> = preferences().map { prefs ->
        prefs[KEY_GEOCODING_URL]?.let { validateServiceUrl(it) } ?: DEFAULT_GEOCODING_URL
    }.flowOn(Dispatchers.IO)

    suspend fun getDistanceFormat(): DistanceFormat = distanceFormat().first()
    suspend fun getDefaultZoom(): Float = defaultZoom().first()
    suspend fun getOverlayAlpha(): Float = overlayAlpha().first()
    suspend fun getBubbleSizeDp(): Float = bubbleSizeDp().first()
    suspend fun isOcrEnabled(): Boolean = ocrEnabled().first()
    suspend fun isGpsEnabled(): Boolean = gpsEnabled().first()
    suspend fun getRoutingBaseUrl(): String = routingBaseUrl().first()
    suspend fun getGeocodingBaseUrl(): String = geocodingBaseUrl().first()

    suspend fun setDistanceFormat(format: DistanceFormat) = edit { prefs ->
        prefs[KEY_DISTANCE_FORMAT] = if (format == DistanceFormat.KM) "km" else "meters"
    }

    suspend fun setDefaultZoom(value: Float) = edit { prefs ->
        prefs[KEY_DEFAULT_ZOOM] = sanitize(value, DEFAULT_ZOOM, MIN_ZOOM, MAX_ZOOM)
    }

    suspend fun setOverlayAlpha(value: Float) = edit { prefs ->
        prefs[KEY_OVERLAY_ALPHA] = sanitize(value, DEFAULT_ALPHA, MIN_ALPHA, MAX_ALPHA)
    }

    suspend fun setBubbleSizeDp(value: Float) = edit { prefs ->
        prefs[KEY_BUBBLE_SIZE] =
            sanitize(value, DEFAULT_BUBBLE_SIZE_DP, MIN_BUBBLE_SIZE_DP, MAX_BUBBLE_SIZE_DP)
    }

    suspend fun setOcrEnabled(value: Boolean) = edit { prefs -> prefs[KEY_OCR_ENABLED] = value }
    suspend fun setGpsEnabled(value: Boolean) = edit { prefs -> prefs[KEY_GPS_ENABLED] = value }

    /** Returns false (and saves nothing) when [value] is not a valid service URL. */
    suspend fun setRoutingBaseUrl(value: String): Boolean {
        val normalized = validateServiceUrl(value) ?: return false
        edit { prefs -> prefs[KEY_ROUTING_URL] = normalized }
        return true
    }

    /** Returns false (and saves nothing) when [value] is not a valid service URL. */
    suspend fun setGeocodingBaseUrl(value: String): Boolean {
        val normalized = validateServiceUrl(value) ?: return false
        edit { prefs -> prefs[KEY_GEOCODING_URL] = normalized }
        return true
    }

    // ---- In-app update / remote config bookkeeping ----

    suspend fun getLastUpdateCheckMs(): Long =
        preferences().map { it[KEY_LAST_UPDATE_CHECK_MS] ?: 0L }.first()

    suspend fun setLastUpdateCheckMs(value: Long) = edit { prefs ->
        prefs[KEY_LAST_UPDATE_CHECK_MS] = value
    }

    /** Last successfully fetched remote-config JSON, for offline display. */
    suspend fun getCachedRemoteConfig(): String? =
        preferences().map { it[KEY_CACHED_REMOTE_CONFIG] }.first()

    suspend fun setCachedRemoteConfig(json: String) = edit { prefs ->
        prefs[KEY_CACHED_REMOTE_CONFIG] = json
    }

    fun dismissedAnnouncement(): Flow<String?> =
        preferences().map { it[KEY_DISMISSED_ANNOUNCEMENT] }.flowOn(Dispatchers.IO)

    suspend fun setDismissedAnnouncement(text: String) = edit { prefs ->
        prefs[KEY_DISMISSED_ANNOUNCEMENT] = text
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        requireStore().edit { prefs -> block(prefs) }
    }

    /**
     * Normalizes a user-entered service base URL, or returns null if it is
     * not acceptable. Rules: https only (a missing scheme is filled in as
     * https; any other scheme is rejected), a real host is required, no
     * credentials, query, fragment, whitespace or backslashes. A path is
     * allowed (self-hosted OSRM/Nominatim) and a trailing slash is ensured,
     * as Retrofit base URLs require one. Blank input is invalid here;
     * callers substitute the default first if they want that behavior.
     */
    fun validateServiceUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
        if (trimmed.contains('?') || trimmed.contains('#') || trimmed.contains('\\')) return null

        val candidate = if (trimmed.contains("://") || hasSchemeLikePrefix(trimmed)) {
            trimmed
        } else {
            "https://$trimmed"
        }

        val uri = try {
            URI(candidate)
        } catch (e: URISyntaxException) {
            return null
        }
        if (uri.scheme?.lowercase(Locale.US) != "https") return null
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
        val host = uri.host?.lowercase(Locale.US)
        if (host.isNullOrBlank()) return null
        if (!host.contains(':')) {
            // DNS name or IPv4 (IPv6 hosts contain ':' and skip this check).
            val labels = host.split('.')
            if (labels.any { it.isEmpty() || it.startsWith('-') || it.endsWith('-') }) return null
        }
        val port = uri.port
        if (port != -1 && port !in 1..65535) return null

        val rawPath = uri.rawPath ?: ""
        val path = when {
            rawPath.isEmpty() -> "/"
            rawPath.endsWith("/") -> rawPath
            else -> "$rawPath/"
        }
        val hostPart = if (host.contains(':')) "[$host]" else host
        val portPart = if (port == -1) "" else ":$port"
        return "https://$hostPart$portPart$path"
    }

    /**
     * True for "http:example.com"-style input (a scheme without "//"), so it
     * is rejected instead of being treated as a host. "host:5000" is not
     * scheme-like: the part after the colon starts with a digit (a port).
     */
    private fun hasSchemeLikePrefix(value: String): Boolean {
        val colon = value.indexOf(':')
        if (colon <= 0) return false
        val slash = value.indexOf('/')
        if (slash != -1 && slash < colon) return false
        if (!value[0].isLetter()) return false
        val prefix = value.substring(0, colon)
        if (!prefix.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) return false
        return value.getOrNull(colon + 1)?.isDigit() != true
    }
}
