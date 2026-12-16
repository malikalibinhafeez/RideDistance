package com.ridedistance.app.data

import android.content.Context
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.LocationFix
import com.ridedistance.app.data.model.OcrResult
import com.ridedistance.app.data.model.Place
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class RideSession(
    val pickup: Place? = null,
    val dropoff: Place? = null,
    /**
     * Address text as read from the inDrive screen by auto-detect, for
     * display when that side could not be geocoded (no [Place], and we
     * never invent coordinates). In-memory only, like everything here.
     */
    val pickupLabel: String? = null,
    val dropoffLabel: String? = null,
    val rider: LocationFix? = null,
    val pickupDistanceMeters: Double? = null,
    val dropoffDistanceMeters: Double? = null,
    val totalDistanceMeters: Double? = null,
    /** Fare in whole rupees as read from the inDrive offer screen by
     *  auto-detect; null for manual calculations. Cleared whenever the
     *  ride inputs change so it never leaks into another ride. */
    val farePkr: Int? = null,
    val routePoints: List<Coordinate> = emptyList(),
    val isCalculating: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val demoMode: Boolean = false,
    /**
     * Bumped whenever the ride inputs change (pickup, drop-off, demo mode,
     * clear). A calculation captures this at start and must only apply its
     * result/error while it is unchanged, so a stale in-flight calculation
     * can never overwrite a newer edit. Deliberately NOT bumped by
     * [RideSessionRepository.setRider]: the calculation itself stores the
     * GPS fix it fetched, and bumping there would invalidate its own result.
     */
    val generation: Long = 0L
)

object RideSessionRepository {
    private val _session = MutableStateFlow(RideSession())
    val session: StateFlow<RideSession> = _session.asStateFlow()

    private val _pendingOcr = MutableStateFlow<OcrResult?>(null)
    val pendingOcr: StateFlow<OcrResult?> = _pendingOcr.asStateFlow()

    /** Current ride-input generation; see [RideSession.generation]. */
    val currentGeneration: Long
        get() = _session.value.generation

    fun init(context: Context) {
        // Kept for symmetry with SettingsRepository; session state is in memory only
        // so no ride details are persisted.
        @Suppress("UNUSED_VARIABLE") val appContext = context.applicationContext
    }

    /**
     * Applies [block] atomically. If the block changes pickup, drop-off or
     * demo mode without already bumping [RideSession.generation] (the
     * internal setters bump it themselves), the generation is bumped here so
     * direct `update { copy(pickup = ..., demoMode = ...) }` callers (demo
     * loading) also invalidate any in-flight calculation. Entering demo mode
     * drops a non-demo (real GPS) rider, and leaving demo mode drops the
     * demo rider, unless the block itself supplied a rider for the new mode.
     */
    fun update(block: RideSession.() -> RideSession) {
        _session.update { current ->
            val next = current.block()
            val inputsChanged = next.pickup != current.pickup ||
                next.dropoff != current.dropoff ||
                next.demoMode != current.demoMode
            val riderAdjusted = when {
                next.demoMode == current.demoMode -> next
                next.demoMode && next.rider?.source != "demo" -> next.copy(rider = null)
                !next.demoMode && next.rider?.source == "demo" -> next.copy(rider = null)
                else -> next
            }
            if (inputsChanged && riderAdjusted.generation == current.generation) {
                riderAdjusted.copy(
                    generation = current.generation + 1,
                    isCalculating = false,
                    farePkr = null
                )
            } else {
                riderAdjusted
            }
        }
    }

    fun setPickup(place: Place?) = update {
        val newDemoMode = place.isDemo && dropoff.isDemo
        copy(
            pickup = place,
            pickupLabel = null,
            rider = riderForMode(newDemoMode),
            pickupDistanceMeters = null,
            dropoffDistanceMeters = null,
            totalDistanceMeters = null,
            farePkr = null,
            routePoints = emptyList(),
            demoMode = newDemoMode,
            isCalculating = false,
            error = null,
            message = null,
            generation = generation + 1
        )
    }

    fun setDropoff(place: Place?) = update {
        val newDemoMode = place.isDemo && pickup.isDemo
        copy(
            dropoff = place,
            dropoffLabel = null,
            rider = riderForMode(newDemoMode),
            pickupDistanceMeters = null,
            dropoffDistanceMeters = null,
            totalDistanceMeters = null,
            farePkr = null,
            routePoints = emptyList(),
            demoMode = newDemoMode,
            isCalculating = false,
            error = null,
            message = null,
            generation = generation + 1
        )
    }

    fun setRider(fix: LocationFix?) = update {
        copy(
            rider = fix,
            pickupDistanceMeters = null,
            totalDistanceMeters = null,
            routePoints = emptyList()
        )
    }

    /**
     * [setRider] applied only if [generation] is still current. Used by the
     * calculation so a GPS fix fetched for an older ride cannot overwrite
     * the rider of a ride edited (or demo-loaded, or cleared) meanwhile.
     * Returns whether the fix was applied.
     */
    fun setRiderIfGeneration(generation: Long, fix: LocationFix?): Boolean {
        var applied = false
        _session.update { current ->
            if (current.generation == generation) {
                applied = true
                current.copy(
                    rider = fix,
                    pickupDistanceMeters = null,
                    totalDistanceMeters = null,
                    routePoints = emptyList()
                )
            } else {
                applied = false
                current
            }
        }
        return applied
    }

    fun setOcr(result: OcrResult?) {
        _pendingOcr.value = result
    }

    fun setCalculating(active: Boolean) = update { copy(isCalculating = active) }

    /**
     * [setCalculating] applied only if [generation] is still current, so a
     * calculation cannot switch the flag back on (or off) after an edit has
     * already reset it for a newer generation. Returns whether it applied.
     */
    fun setCalculatingIfGeneration(generation: Long, active: Boolean): Boolean {
        var applied = false
        _session.update { current ->
            if (current.generation == generation) {
                applied = true
                current.copy(isCalculating = active)
            } else {
                applied = false
                current
            }
        }
        return applied
    }

    fun setDistances(pickupMeters: Double?, dropoffMeters: Double?, points: List<Coordinate>) = update {
        copy(
            pickupDistanceMeters = pickupMeters,
            dropoffDistanceMeters = dropoffMeters,
            totalDistanceMeters = listOfNotNull(pickupMeters, dropoffMeters).sum().takeIf {
                pickupMeters != null && dropoffMeters != null
            },
            routePoints = points,
            isCalculating = false,
            error = null,
            message = "Calculated road distance. Confirm with the rider before quoting a fare."
        )
    }

    /**
     * [setDistances] applied only if [generation] is still current, checked
     * atomically with the write so an edit landing between the caller's
     * check and this write cannot be overwritten by a stale result. A
     * non-null [warning] (e.g. stale GPS) is shown as the error instead of
     * the success message; the distances themselves are kept either way.
     * Returns whether the result was applied.
     */
    fun setDistancesIfGeneration(
        generation: Long,
        pickupMeters: Double?,
        dropoffMeters: Double?,
        points: List<Coordinate>,
        warning: String? = null
    ): Boolean {
        var applied = false
        _session.update { current ->
            if (current.generation == generation) {
                applied = true
                current.copy(
                    pickupDistanceMeters = pickupMeters,
                    dropoffDistanceMeters = dropoffMeters,
                    totalDistanceMeters = listOfNotNull(pickupMeters, dropoffMeters).sum().takeIf {
                        pickupMeters != null && dropoffMeters != null
                    },
                    routePoints = points,
                    isCalculating = false,
                    error = warning,
                    message = if (warning == null) {
                        "Calculated road distance. Confirm with the rider before quoting a fare."
                    } else {
                        null
                    }
                )
            } else {
                applied = false
                current
            }
        }
        return applied
    }

    /**
     * Sets [message] as the error, clearing any distances, route and info
     * message so a stale result is never shown next to an error. Passing
     * null only clears the error and leaves distances untouched.
     */
    fun setError(message: String?) = update {
        if (message == null) {
            copy(error = null, isCalculating = false)
        } else {
            copy(
                error = message,
                pickupDistanceMeters = null,
                dropoffDistanceMeters = null,
                totalDistanceMeters = null,
                farePkr = null,
                routePoints = emptyList(),
                message = null,
                isCalculating = false
            )
        }
    }

    /** [setError] applied only if [generation] is still current. */
    fun setErrorIfGeneration(generation: Long, message: String): Boolean {
        var applied = false
        _session.update { current ->
            if (current.generation == generation) {
                applied = true
                current.copy(
                    error = message,
                    pickupDistanceMeters = null,
                    dropoffDistanceMeters = null,
                    totalDistanceMeters = null,
                    farePkr = null,
                    routePoints = emptyList(),
                    message = null,
                    isCalculating = false
                )
            } else {
                applied = false
                current
            }
        }
        return applied
    }

    /** Sets the info [message], clearing any error so the two never coexist. */
    fun setMessage(message: String?) = update { copy(message = message, error = null) }

    /**
     * Applies an auto-detected ride whose distances are already known
     * (inDrive's own screen numbers and/or a routed pickup leg) because
     * at least one address could not be geocoded. Either [Place] may be
     * null; the screen-read [pickupLabel]/[dropoffLabel] are kept for
     * display instead of invented coordinates. Bumps the generation so
     * any in-flight manual calculation cannot overwrite this result,
     * and total is pickup + ride whenever both legs are known.
     */
    fun setAutoDetected(
        pickup: Place?,
        dropoff: Place?,
        pickupLabel: String?,
        dropoffLabel: String?,
        pickupMeters: Double?,
        dropoffMeters: Double?,
        farePkr: Int? = null,
        message: String
    ) = update {
        copy(
            pickup = pickup,
            dropoff = dropoff,
            pickupLabel = pickupLabel,
            dropoffLabel = dropoffLabel,
            pickupDistanceMeters = pickupMeters,
            dropoffDistanceMeters = dropoffMeters,
            totalDistanceMeters = if (pickupMeters != null && dropoffMeters != null) {
                pickupMeters + dropoffMeters
            } else {
                null
            },
            farePkr = farePkr,
            routePoints = emptyList(),
            demoMode = false,
            isCalculating = false,
            error = null,
            message = message,
            generation = generation + 1
        )
    }

    fun setDemoMode(enabled: Boolean) = update {
        copy(
            demoMode = enabled,
            // Activating demo must not keep the phone's real GPS rider; it
            // stays null until a demo rider is set. Deactivating likewise
            // drops the sample rider.
            rider = riderForMode(enabled),
            pickupDistanceMeters = null,
            dropoffDistanceMeters = null,
            totalDistanceMeters = null,
            farePkr = null,
            routePoints = emptyList(),
            isCalculating = false,
            error = null,
            message = if (enabled) "DEMO MODE — sample locations only. Not a real ride." else null,
            generation = generation + 1
        )
    }

    fun clearRide() {
        _pendingOcr.value = null
        update {
            copy(
                pickup = null,
                dropoff = null,
                pickupLabel = null,
                dropoffLabel = null,
                rider = null,
                pickupDistanceMeters = null,
                dropoffDistanceMeters = null,
                totalDistanceMeters = null,
                farePkr = null,
                routePoints = emptyList(),
                demoMode = false,
                error = null,
                message = null,
                isCalculating = false,
                generation = generation + 1
            )
        }
    }
}

private val Place?.isDemo: Boolean
    get() = this?.id?.startsWith("demo-") == true

/**
 * The rider to keep for [demoMode]: in demo mode only a sample rider
 * (source "demo") may remain, so an old real GPS fix is dropped to null
 * until a demo rider is set; outside demo mode a sample rider is dropped
 * so it is never treated as the phone's real position.
 */
private fun RideSession.riderForMode(demoMode: Boolean): LocationFix? = when {
    demoMode && rider?.source != "demo" -> null
    !demoMode && this.demoMode && rider?.source == "demo" -> null
    else -> rider
}
