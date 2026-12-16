package com.ridedistance.app.autodetect

import android.content.Context
import com.ridedistance.app.data.DetectDiagnostics
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Proactively asks Google Play to download the unbundled ML Kit OCR
 * model (at overlay start / accessibility-service connect) so the
 * first ride offer can already read the map bubble, instead of the
 * model arriving only after a failed first attempt. Fire-and-forget:
 * any failure just leaves the previous partial-panel behaviour, and
 * the next offer retries.
 */
object OcrModuleInstaller {

    fun requestInstall(context: Context) {
        try {
            val recognizer = TextRecognition.getClient(
                TextRecognizerOptions.DEFAULT_OPTIONS
            )
            val request = ModuleInstallRequest.newBuilder()
                .addApi(recognizer)
                .build()
            val client = ModuleInstall.getClient(context)
            client.areModulesAvailable(recognizer)
                .addOnSuccessListener { response ->
                    DetectDiagnostics.update {
                        it.copy(
                            ocrModel = if (response.areModulesAvailable())
                                "downloaded" else "NOT downloaded yet"
                        )
                    }
                }
                .addOnFailureListener { e ->
                    DetectDiagnostics.update {
                        it.copy(ocrModel = "check failed: " + e.message)
                    }
                }
            client.installModules(request)
                .addOnCompleteListener { recognizer.close() }
        } catch (_: Exception) {
            // No Play services / module API unavailable: OCR attempts
            // will fail silently and the panel stays partial.
        }
    }
}
