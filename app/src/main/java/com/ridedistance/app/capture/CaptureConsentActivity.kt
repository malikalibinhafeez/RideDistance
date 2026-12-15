package com.ridedistance.app.capture

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.ridedistance.app.data.OverlayStatusRepository
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.overlay.OverlayService
import com.ridedistance.app.utils.ErrorMessages

/**
 * Invisible consent screen. It shows only Android's MediaProjection dialog and
 * finishes immediately afterwards, so the rider returns to inDrive instead of
 * being left inside RideDistance.
 */
class CaptureConsentActivity : ComponentActivity() {
    private val mediaProjectionManager by lazy {
        getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    }

    private val consentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            OverlayService.start(this)
            OverlayService.deliverCapture(this, result.resultCode, data)
        } else {
            OverlayStatusRepository.setCaptureAuthorized(false)
            RideSessionRepository.setError(ErrorMessages.CAPTURE_DENIED)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }
        try {
            consentLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
        } catch (_: Exception) {
            RideSessionRepository.setError(ErrorMessages.CAPTURE_DENIED)
            finish()
        }
    }
}
