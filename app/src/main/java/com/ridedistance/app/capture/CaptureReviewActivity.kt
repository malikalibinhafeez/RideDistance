package com.ridedistance.app.capture

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ridedistance.app.ui.RideDistanceTheme
import kotlinx.coroutines.launch

class CaptureReviewActivity : ComponentActivity() {
    private val viewModel: CaptureReviewViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.finished.collect { finish() }
            }
        }

        setContent {
            RideDistanceTheme {
                CaptureReviewScreen(viewModel = viewModel, onClose = { finish() })
            }
        }
    }
}
