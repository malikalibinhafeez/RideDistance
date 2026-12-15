package com.ridedistance.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object OverlayStatusRepository {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _isCaptureAuthorized = MutableStateFlow(false)
    val isCaptureAuthorized: StateFlow<Boolean> = _isCaptureAuthorized.asStateFlow()

    private val _lastMessage = MutableStateFlow<String?>(null)
    val lastMessage: StateFlow<String?> = _lastMessage.asStateFlow()

    fun setRunning(value: Boolean) {
        _isRunning.value = value
        if (!value) _isCaptureAuthorized.value = false
    }

    fun setCaptureAuthorized(value: Boolean) {
        _isCaptureAuthorized.value = value
    }

    fun setMessage(value: String?) {
        _lastMessage.value = value
    }

    // Auto-detect asks the overlay panel to expand when it finds a ride.
    // A counter (not a Boolean) so every request is a distinct emission
    // even if the rider minimised the panel in between.
    private val _expandRequests = MutableStateFlow(0L)
    val expandRequests: StateFlow<Long> = _expandRequests.asStateFlow()

    fun requestExpand() {
        _expandRequests.value += 1
    }
}
