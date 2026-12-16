package com.ridedistance.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object OverlayStatusRepository {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _lastMessage = MutableStateFlow<String?>(null)
    val lastMessage: StateFlow<String?> = _lastMessage.asStateFlow()

    fun setRunning(value: Boolean) {
        _isRunning.value = value
    }

    fun setMessage(value: String?) {
        _lastMessage.value = value
    }

    // Only used when the rider enables "Panel auto-open" in
    // Settings (default off: tap the bubble to open).
    private val _expandRequests = MutableStateFlow(0L)
    val expandRequests: StateFlow<Long> = _expandRequests.asStateFlow()

    fun requestExpand() {
        _expandRequests.value += 1
    }

    // Auto-detect asks the panel to minimise when the offer screen
    // goes away (back to the request list), so stale numbers do not
    // sit over unrelated screens.
    private val _minimizeRequests = MutableStateFlow(0L)
    val minimizeRequests: StateFlow<Long> = _minimizeRequests.asStateFlow()

    fun requestMinimize() {
        _minimizeRequests.value += 1
    }
}
