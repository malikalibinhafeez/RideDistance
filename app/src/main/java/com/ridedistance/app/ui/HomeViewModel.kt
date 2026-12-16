package com.ridedistance.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import com.ridedistance.app.utils.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PermissionSnapshot(
    val overlay: Boolean = false,
    val notifications: Boolean = false
)

class HomeViewModel : ViewModel() {
    private val _permissions = MutableStateFlow(PermissionSnapshot())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    fun refreshPermissions(context: Context) {
        _permissions.value = PermissionSnapshot(
            overlay = PermissionHelper.hasOverlayPermission(context),
            notifications = PermissionHelper.hasNotificationPermission(context)
        )
    }
}
