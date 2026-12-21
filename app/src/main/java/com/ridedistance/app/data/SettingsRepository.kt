package com.ridedistance.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ridedistance.app.data.model.DistanceFormat
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private val Context.rideDataStore: DataStore<Preferences> by preferencesDataStore(name = "ride_distance_prefs")

object SettingsRepository {
    // Ranges match the SettingsScreen sliders; values are clamped to these
    // on both read and write so a corrupt/out-of-range stored value can
    // never reach the UI (e.g. a Slider value outside its range crashes).
    const val MIN_ALPHA = 0.5f
    const val MAX_ALPHA = 1f
    const val DEFAULT_ALPHA = 0.94f
    const val MIN_BUBBLE_SIZE_DP = 48f
    const val MAX_BUBBLE_SIZE_DP = 80f
    const val DEFAULT_BUBBLE_SIZE_DP = 56f

    private val KEY_DISTANCE_FORMAT = stringPreferencesKey("distance_format")
    private val KEY_OVERLAY_ALPHA = floatPreferencesKey("overlay_alpha")
    private val KEY_BUBBLE_SIZE = floatPreferencesKey("bubble_size_dp")
    private val KEY_PANEL_AUTO_OPEN = booleanPreferencesKey("panel_auto_open")
    private val KEY_PREFERRED_AREAS = stringPreferencesKey("preferred_areas")
    private val KEY_LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
    private val KEY_CACHED_REMOTE_CONFIG = stringPreferencesKey("cached_remote_config")
    private val KEY_DISMISSED_ANNOUNCEMENT = stringPreferencesKey("dismissed_announcement")
    private val KEY_INSTALL_ID = stringPreferencesKey("anonymous_install_id")
    private val KEY_FIRST_OPEN_SENT = booleanPreferencesKey("first_open_sent")
    private val KEY_LAST_DAILY_ACTIVE = stringPreferencesKey("last_daily_active_date")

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

    fun overlayAlpha(): Flow<Float> = preferences().map { prefs ->
        sanitize(prefs[KEY_OVERLAY_ALPHA] ?: DEFAULT_ALPHA, DEFAULT_ALPHA, MIN_ALPHA, MAX_ALPHA)
    }.flowOn(Dispatchers.IO)

    fun bubbleSizeDp(): Flow<Float> = preferences().map { prefs ->
        sanitize(
            prefs[KEY_BUBBLE_SIZE] ?: DEFAULT_BUBBLE_SIZE_DP,
            DEFAULT_BUBBLE_SIZE_DP, MIN_BUBBLE_SIZE_DP, MAX_BUBBLE_SIZE_DP
        )
    }.flowOn(Dispatchers.IO)

    suspend fun setDistanceFormat(format: DistanceFormat) = edit { prefs ->
        prefs[KEY_DISTANCE_FORMAT] = if (format == DistanceFormat.KM) "km" else "meters"
    }

    suspend fun setOverlayAlpha(value: Float) = edit { prefs ->
        prefs[KEY_OVERLAY_ALPHA] = sanitize(value, DEFAULT_ALPHA, MIN_ALPHA, MAX_ALPHA)
    }

    /** Panel auto-open on ride detection. Default OFF: the rider
     * taps the bubble when he wants the panel. */
    fun panelAutoOpen(): Flow<Boolean> = preferences().map { prefs ->
        prefs[KEY_PANEL_AUTO_OPEN] ?: false
    }.flowOn(Dispatchers.IO)

    suspend fun setPanelAutoOpen(value: Boolean) = edit { prefs ->
        prefs[KEY_PANEL_AUTO_OPEN] = value
    }

    /**
     * Rider's preferred area names ("Apna Area"), one per line in
     * storage, order preserved. Unlimited; matching is done by
     * PreferredAreas against the drop-off address text.
     */
    fun preferredAreas(): Flow<List<String>> = preferences().map { prefs ->
        prefs[KEY_PREFERRED_AREAS]
            ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: emptyList()
    }.flowOn(Dispatchers.IO)

    suspend fun setPreferredAreas(areas: List<String>) = edit { prefs ->
        prefs[KEY_PREFERRED_AREAS] = areas
            .map { it.trim().replace("\n", " ") }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    suspend fun setBubbleSizeDp(value: Float) = edit { prefs ->
        prefs[KEY_BUBBLE_SIZE] =
            sanitize(value, DEFAULT_BUBBLE_SIZE_DP, MIN_BUBBLE_SIZE_DP, MAX_BUBBLE_SIZE_DP)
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

    // ---- Anonymous install counting (no personal data) ----

    suspend fun getOrCreateInstallId(generate: () -> String): String {
        preferences().map { it[KEY_INSTALL_ID] }.first()?.let { return it }
        val created = generate()
        edit { prefs -> prefs[KEY_INSTALL_ID] = created }
        return created
    }

    suspend fun getFirstOpenSent(): Boolean =
        preferences().map { it[KEY_FIRST_OPEN_SENT] ?: false }.first()

    suspend fun setFirstOpenSent(value: Boolean) = edit { prefs ->
        prefs[KEY_FIRST_OPEN_SENT] = value
    }

    suspend fun getLastDailyActiveDate(): String? =
        preferences().map { it[KEY_LAST_DAILY_ACTIVE] }.first()

    suspend fun setLastDailyActiveDate(value: String) = edit { prefs ->
        prefs[KEY_LAST_DAILY_ACTIVE] = value
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        requireStore().edit { prefs -> block(prefs) }
    }
}
