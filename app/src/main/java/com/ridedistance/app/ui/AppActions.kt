package com.ridedistance.app.ui

data class AppActions(
    val requestOverlayPermission: () -> Unit,
    val requestNotificationPermission: () -> Unit,
    val startOverlay: () -> Unit,
    val stopOverlay: () -> Unit,
    val toast: (String) -> Unit
)
