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
}
