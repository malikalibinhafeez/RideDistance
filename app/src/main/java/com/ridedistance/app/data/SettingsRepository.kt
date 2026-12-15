package com.ridedistance.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ridedistance.app.data.model.DistanceFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val Context.rideDataStore: DataStore<Preferences> by preferencesDataStore(name = "ride_distance_prefs")

object SettingsRepository {
    const val DEFAULT_ROUTING_URL = "https://router.project-osrm.org/"
    const val DEFAULT_GEOCODING_URL = "https://nominatim.openstreetmap.org/"

    private val KEY_DISTANCE_FORMAT = stringPreferencesKey("distance_format")
    private val KEY_DEFAULT_ZOOM = floatPreferencesKey("default_map_zoom")
    private val KEY_OVERLAY_ALPHA = floatPreferencesKey("overlay_alpha")
    private val KEY_BUBBLE_SIZE = floatPreferencesKey("bubble_size_dp")
    private val KEY_OCR_ENABLED = booleanPreferencesKey("ocr_enabled")
    private val KEY_GPS_ENABLED = booleanPreferencesKey("gps_enabled")
    private val KEY_AUTO_CALCULATE = booleanPreferencesKey("auto_calculate")
    private val KEY_ROUTING_URL = stringPreferencesKey("routing_base_url")
    private val KEY_GEOCODING_URL = stringPreferencesKey("geocoding_base_url")

    @Volatile
    private var store: DataStore<Preferences>? = null

    fun init(context: Context) {
        if (store == null) store = context.applicationContext.rideDataStore
    }

    private fun requireStore(): DataStore<Preferences> =
        store ?: error("SettingsRepository is not initialized")

    fun distanceFormat(): Flow<DistanceFormat> = requireStore().data.map { prefs ->
        if (prefs[KEY_DISTANCE_FORMAT] == "meters") DistanceFormat.METERS else DistanceFormat.KM
    }.flowOn(Dispatchers.IO)

    fun defaultZoom(): Flow<Float> = requireStore().data.map { prefs ->
        prefs[KEY_DEFAULT_ZOOM] ?: 15f
    }.flowOn(Dispatchers.IO)

    fun overlayAlpha(): Flow<Float> = requireStore().data.map { prefs ->
        prefs[KEY_OVERLAY_ALPHA] ?: 0.94f
    }.flowOn(Dispatchers.IO)

    fun bubbleSizeDp(): Flow<Float> = requireStore().data.map { prefs ->
        prefs[KEY_BUBBLE_SIZE] ?: 56f
    }.flowOn(Dispatchers.IO)

    fun ocrEnabled(): Flow<Boolean> = requireStore().data.map { prefs ->
        prefs[KEY_OCR_ENABLED] ?: true
    }.flowOn(Dispatchers.IO)

    fun gpsEnabled(): Flow<Boolean> = requireStore().data.map { prefs ->
        prefs[KEY_GPS_ENABLED] ?: true
    }.flowOn(Dispatchers.IO)

    fun autoCalculate(): Flow<Boolean> = requireStore().data.map { prefs ->
        prefs[KEY_AUTO_CALCULATE] ?: true
    }.flowOn(Dispatchers.IO)

    fun routingBaseUrl(): Flow<String> = requireStore().data.map { prefs ->
        prefs[KEY_ROUTING_URL] ?: DEFAULT_ROUTING_URL
    }.flowOn(Dispatchers.IO)

    fun geocodingBaseUrl(): Flow<String> = requireStore().data.map { prefs ->
        prefs[KEY_GEOCODING_URL] ?: DEFAULT_GEOCODING_URL
    }.flowOn(Dispatchers.IO)

    suspend fun getDistanceFormat(): DistanceFormat = distanceFormat().first()
    suspend fun getDefaultZoom(): Float = defaultZoom().first()
    suspend fun getOverlayAlpha(): Float = overlayAlpha().first()
    suspend fun getBubbleSizeDp(): Float = bubbleSizeDp().first()
    suspend fun isOcrEnabled(): Boolean = ocrEnabled().first()
    suspend fun isGpsEnabled(): Boolean = gpsEnabled().first()
    suspend fun isAutoCalculateEnabled(): Boolean = autoCalculate().first()
    suspend fun getRoutingBaseUrl(): String = routingBaseUrl().first()
    suspend fun getGeocodingBaseUrl(): String = geocodingBaseUrl().first()

    suspend fun setDistanceFormat(format: DistanceFormat) = edit { prefs ->
        prefs[KEY_DISTANCE_FORMAT] = if (format == DistanceFormat.KM) "km" else "meters"
    }

    suspend fun setDefaultZoom(value: Float) = edit { prefs -> prefs[KEY_DEFAULT_ZOOM] = value }
    suspend fun setOverlayAlpha(value: Float) = edit { prefs -> prefs[KEY_OVERLAY_ALPHA] = value }
    suspend fun setBubbleSizeDp(value: Float) = edit { prefs -> prefs[KEY_BUBBLE_SIZE] = value }
    suspend fun setOcrEnabled(value: Boolean) = edit { prefs -> prefs[KEY_OCR_ENABLED] = value }
    suspend fun setGpsEnabled(value: Boolean) = edit { prefs -> prefs[KEY_GPS_ENABLED] = value }
    suspend fun setAutoCalculate(value: Boolean) = edit { prefs -> prefs[KEY_AUTO_CALCULATE] = value }
    suspend fun setRoutingBaseUrl(value: String) = edit { prefs ->
        prefs[KEY_ROUTING_URL] = normalizeUrl(value, DEFAULT_ROUTING_URL)
    }
    suspend fun setGeocodingBaseUrl(value: String) = edit { prefs ->
        prefs[KEY_GEOCODING_URL] = normalizeUrl(value, DEFAULT_GEOCODING_URL)
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        requireStore().edit { prefs -> block(prefs) }
    }

    private fun normalizeUrl(raw: String, fallback: String): String =
        validateAndNormalizeHttpsUrl(raw) ?: fallback

    /**
     * Validates and normalizes a user-supplied base URL. Plain `http://` is
     * rejected because `usesCleartextTraffic="false"` in the manifest blocks
     * cleartext requests at runtime.
     */
    fun validateAndNormalizeHttpsUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("http://", ignoreCase = true)) return null
        val withScheme = if (trimmed.startsWith("https://", ignoreCase = true)) trimmed else "https://$trimmed"
        val parsed = withScheme.toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps || parsed.host.isBlank()) return null
        val normalized = parsed.toString()
        return if (normalized.endsWith("/")) normalized else "$normalized/"
    }
}
