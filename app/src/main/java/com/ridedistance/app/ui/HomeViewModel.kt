package com.ridedistance.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.model.LocationFix
import com.ridedistance.app.data.model.Place
import com.ridedistance.app.location.AppLocationManager
import com.ridedistance.app.location.LocationResult
import com.ridedistance.app.utils.ErrorMessages
import com.ridedistance.app.utils.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PermissionSnapshot(
    val overlay: Boolean = false,
    /** Any location permission (fine or coarse); kept for existing checks. */
    val location: Boolean = false,
    /** Fine vs coarse distinction so coarse-only is not shown as "Ready". */
    val locationPermission: PermissionHelper.LocationPermission =
        PermissionHelper.LocationPermission.NONE,
    val notifications: Boolean = false
)

class HomeViewModel : ViewModel() {
    private val _permissions = MutableStateFlow(PermissionSnapshot())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _gpsMessage = MutableStateFlow<String?>(null)
    val gpsMessage: StateFlow<String?> = _gpsMessage.asStateFlow()

    fun refreshPermissions(context: Context) {
        _permissions.value = PermissionSnapshot(
            overlay = PermissionHelper.hasOverlayPermission(context),
            location = PermissionHelper.hasLocationPermission(context),
            locationPermission = PermissionHelper.locationPermission(context),
            notifications = PermissionHelper.hasNotificationPermission(context)
        )
    }

    fun refreshGps(context: Context) {
        _gpsMessage.value = "Getting one GPS fix…"
        viewModelScope.launch {
            when (val result = AppLocationManager.currentFix(context)) {
                is LocationResult.Success -> {
                    val fix: LocationFix = result.fix
                    RideSessionRepository.setRider(fix)
                    _gpsMessage.value = AppLocationManager.describe(fix)
                }
                is LocationResult.Failure -> _gpsMessage.value = result.message
            }
        }
    }

    fun loadDemo() {
        RideSessionRepository.update {
            copy(
                pickup = Place(
                    id = "demo-pickup",
                    name = "DEMO: Liberty Market, Gulberg",
                    address = "Sample pickup — Gulberg, Lahore",
                    latitude = 31.5570,
                    longitude = 74.3390
                ),
                dropoff = Place(
                    id = "demo-dropoff",
                    name = "DEMO: DHA Phase 5",
                    address = "Sample drop-off — DHA, Lahore",
                    latitude = 31.4647,
                    longitude = 74.3750
                ),
                rider = LocationFix(
                    latitude = 31.5447,
                    longitude = 74.3440,
                    accuracyMeters = 20f,
                    timestampMillis = System.currentTimeMillis(),
                    source = "demo"
                ),
                demoMode = true,
                pickupDistanceMeters = null,
                dropoffDistanceMeters = null,
                totalDistanceMeters = null,
                routePoints = emptyList(),
                error = null,
                message = "DEMO MODE — sample locations only. Distances, if shown, are still calculated from OSRM."
            )
        }
    }

    val locationHint = ErrorMessages.LOCATION_DENIED
}
