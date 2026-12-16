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

    // Auto-detect hides the whole overlay for the fraction of a
    // second it takes the offer screenshot. The panel/bubble used
    // to sit over the map bubble in that screenshot (translucent
    // black over lime), which both dimmed the bubble colour below
    // the classifier thresholds and fed the panel's own numbers
    // back into OCR — the common cause of blank/wrong ride values
    // on device (2026-12-16).
    private val _hiddenForScreenshot = MutableStateFlow(false)
    val hiddenForScreenshot: StateFlow<Boolean> =
        _hiddenForScreenshot.asStateFlow()

    fun setHiddenForScreenshot(value: Boolean) {
        _hiddenForScreenshot.value = value
    }
}
