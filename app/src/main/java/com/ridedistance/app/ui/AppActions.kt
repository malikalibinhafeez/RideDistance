package com.ridedistance.app.ui

data class AppActions(
    val requestOverlayPermission: () -> Unit,
    val requestUsageAccess: () -> Unit,
    val requestLocationPermission: () -> Unit,
    val requestNotificationPermission: () -> Unit,
    val startOverlay: () -> Unit,
    val stopOverlay: () -> Unit,
    val requestCapture: () -> Unit,
    val openCaptureReview: () -> Unit,
    val toast: (String) -> Unit
)

val NoOpActions = AppActions(
    requestOverlayPermission = {},
    requestUsageAccess = {},
    requestLocationPermission = {},
    requestNotificationPermission = {},
    startOverlay = {},
    stopOverlay = {},
    requestCapture = {},
    openCaptureReview = {},
    toast = {}
)
