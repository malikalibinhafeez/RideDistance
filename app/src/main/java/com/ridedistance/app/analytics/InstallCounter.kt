package com.ridedistance.app.analytics

import com.ridedistance.app.BuildConfig
import com.ridedistance.app.data.SettingsRepository
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Anonymous install/active counting so Malik knows how many riders
 * installed the app and how many use it daily.
 *
 * Privacy: the only values sent are a random install id generated in
 * the app (stored locally, never tied to a person), the app version,
 * the event type and the date. No name, phone, location or device
 * identifiers. Disclosed on Home and in the README. Remote config
 * `analyticsEnabled` is the kill-switch.
 *
 * Existing users count as an install on first open after updating to
 * v1.2.1 (the first version with counting).
 */
object InstallCounter {

    private const val PING_URL = "https://rankhive.website/api/ridedistance/ping"

    enum class Event(val wire: String) {
        FIRST_OPEN("first_open"),
        DAILY_ACTIVE("daily_active")
    }

    /** Pure decision logic, unit-tested. */
    fun eventsDue(
        firstOpenSent: Boolean,
        lastDailyActiveDate: String?,
        today: String,
        analyticsEnabled: Boolean
    ): List<Event> {
        if (!analyticsEnabled) return emptyList()
        val due = mutableListOf<Event>()
        if (!firstOpenSent) due += Event.FIRST_OPEN
        if (lastDailyActiveDate != today) due += Event.DAILY_ACTIVE
        return due
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile private var inFlight = false

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Sends due pings silently. Flags are only stamped after a 2xx
     * response, so an offline rider retries on the next launch.
     */
    fun maybePing(analyticsEnabled: Boolean) {
        if (inFlight || !analyticsEnabled) return
        inFlight = true
        scope.launch {
            try {
                val today = LocalDate.now().toString()
                val due = eventsDue(
                    firstOpenSent = SettingsRepository.getFirstOpenSent(),
                    lastDailyActiveDate = SettingsRepository.getLastDailyActiveDate(),
                    today = today,
                    analyticsEnabled = true
                )
                if (due.isEmpty()) return@launch
                val installId = SettingsRepository.getOrCreateInstallId {
                    UUID.randomUUID().toString()
                }
                for (event in due) {
                    if (send(installId, event)) {
                        when (event) {
                            Event.FIRST_OPEN ->
                                SettingsRepository.setFirstOpenSent(true)
                            Event.DAILY_ACTIVE ->
                                SettingsRepository.setLastDailyActiveDate(today)
                        }
                    }
                }
            } catch (_: Exception) {
                // Silent by design; retry next launch.
            } finally {
                inFlight = false
            }
        }
    }

    private suspend fun send(installId: String, event: Event): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val version = BuildConfig.VERSION_NAME.substringBefore("-")
                val json = """{"installId":"$installId","event":"${event.wire}",""" +
                    """"version":"$version"}"""
                val request = Request.Builder()
                    .url(PING_URL)
                    .header("User-Agent", "RideDistance/${BuildConfig.VERSION_NAME} (Android)")
                    .post(json.toRequestBody("application/json".toMediaType()))
                    .build()
                client.newCall(request).execute().use { it.isSuccessful }
            } catch (_: Exception) {
                false
            }
        }
}
