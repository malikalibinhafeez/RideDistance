package com.ridedistance.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ridedistance.app.autodetect.RideAutoDetectService
import com.ridedistance.app.update.UpdateManager
import com.ridedistance.app.update.VersionCompare
import kotlinx.coroutines.launch
import com.ridedistance.app.data.DetectDiagnostics
import com.ridedistance.app.data.OverlayStatusRepository
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.utils.PermissionHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(actions: AppActions, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val viewModel: HomeViewModel = viewModel()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val overlayRunning by OverlayStatusRepository.isRunning.collectAsStateWithLifecycle()
    val overlayMessage by OverlayStatusRepository.lastMessage.collectAsStateWithLifecycle()
    val session by RideSessionRepository.session.collectAsStateWithLifecycle()

    var showMiuiTips by remember { mutableStateOf(false) }
    var autoDetectEnabled by remember {
        mutableStateOf(RideAutoDetectService.isEnabled(context))
    }
    var screenshotCapable by remember {
        mutableStateOf(RideAutoDetectService.hasScreenshotCapability(context))
    }
    val diag by DetectDiagnostics.diag.collectAsStateWithLifecycle()

    val updateState by UpdateManager.state.collectAsStateWithLifecycle()
    val remoteConfig by UpdateManager.config.collectAsStateWithLifecycle()
    val dismissedAnnouncement by androidx.compose.runtime.remember {
        com.ridedistance.app.data.SettingsRepository.dismissedAnnouncement()
    }.collectAsStateWithLifecycle(initialValue = null)
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.refreshPermissions(context)
        // Silent, throttled (6h) update + remote-config check.
        UpdateManager.checkIfDue(context)
    }

    // The rider enables auto-detect in Android Settings and comes back;
    // refresh the card state on every resume so it never lies.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                autoDetectEnabled = RideAutoDetectService.isEnabled(context)
                screenshotCapable =
                    RideAutoDetectService.hasScreenshotCapability(context)
                viewModel.refreshPermissions(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("RideDistance", fontWeight = FontWeight.Bold, color = RankHiveYellow)
                        Text("  •  free by RankHive", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                    }
                },
                actions = {
                    TextButton(onClick = onOpenSettings) { Text("Settings") }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // ---- Remote config: announcement (dismissible) ----
            val announcement = remoteConfig.announcement
            if (announcement.isNotEmpty() && announcement != dismissedAnnouncement) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = RankHiveYellow, contentColor = AppBackground
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            announcement,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            scope.launch {
                                com.ridedistance.app.data.SettingsRepository
                                    .setDismissedAnnouncement(announcement)
                            }
                        }) { Text("✕", color = AppBackground) }
                    }
                }
            }

            // ---- Remote config: banner ----
            if (remoteConfig.bannerText.isNotEmpty()) {
                val bannerUrl = remoteConfig.safeBannerUrl
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardBackground),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (bannerUrl != null) {
                            try {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse(bannerUrl))
                                )
                            } catch (_: Exception) {
                                actions.toast(bannerUrl)
                            }
                        }
                    }
                ) {
                    Text(
                        remoteConfig.bannerText,
                        color = RankHiveYellow,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            // ---- In-app update / forced-upgrade card ----
            val updateInfo = updateState.update
            val belowMin = VersionCompare.isNewer(
                remoteConfig.minSupportedVersion, UpdateManager.currentVersion
            )
            if (updateInfo != null || belowMin) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardBackground),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            if (updateInfo != null) {
                                "Update available: v${updateInfo.version}"
                            } else {
                                "Please update RideDistance"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = RankHiveYellow
                        )
                        Text(
                            when {
                                updateInfo != null && updateInfo.notes.isNotEmpty() ->
                                    updateInfo.notes
                                belowMin ->
                                    "This version is no longer supported. " +
                                        "Update to keep using RideDistance."
                                else -> "A newer version is ready to install."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MutedText,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (updateState.downloading) {
                            Text(
                                "Downloading update… " +
                                    "${updateState.downloadPercent ?: 0}%",
                                color = RankHiveYellow,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        Button(
                            onClick = {
                                if (updateInfo != null) {
                                    UpdateManager.downloadAndInstall(context)
                                } else {
                                    UpdateManager.checkIfDue(context, force = true)
                                }
                            },
                            enabled = !updateState.downloading,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RankHiveYellow, contentColor = AppBackground
                            ),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text(
                                if (updateState.downloading) "Downloading…"
                                else if (updateInfo != null) "Update now"
                                else "Check for update"
                            )
                        }
                        if (updateInfo != null) {
                            TextButton(onClick = { UpdateManager.openReleasePage(context) }) {
                                Text("Open release page instead")
                            }
                        }
                    }
                }
            }
            updateState.message?.let { message ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardBackground),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        Modifier.padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            message,
                            color = WarningAmber,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(vertical = 12.dp)
                        )
                        TextButton(onClick = { UpdateManager.dismissMessage() }) {
                            Text("✕")
                        }
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = CardBackground),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Status", style = MaterialTheme.typography.titleLarge)
                    StatusRow("Overlay permission", permissions.overlay)
                    StatusRow("Notifications", permissions.notifications)
                    StatusRow(
                        label = "Auto-detect",
                        granted = autoDetectEnabled,
                        readyText = "Enabled",
                        neededText = "Not enabled"
                    )
                    overlayMessage?.let {
                        Text(it, color = WarningAmber, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!permissions.notifications) {
                        TextButton(onClick = actions.requestNotificationPermission) {
                            Text("Grant notifications")
                        }
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = CardBackground),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Floating overlay", style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (overlayRunning) "Overlay is active. Ride aaye to bubble par Rs/km dikhega — tap = panel, Minimize = bubble, \u2715 = bubble ghaib."
                        else "Start Overlay dabayein, phir inDrive kholein. Ride aaye to bubble par Rs/km dikhega; tap karne se panel khulega.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedText
                    )
                    Button(
                        onClick = actions.startOverlay,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = RankHiveYellow, contentColor = AppBackground),
                        shape = RoundedCornerShape(16.dp)
                        // Always enabled: if the service is running but the
                        // bubble failed to show (seen on MIUI), tapping Start
                        // again must retry instead of being greyed out.
                    ) { Text("Start Overlay", style = MaterialTheme.typography.titleMedium) }

                    OutlinedButton(
                        onClick = actions.stopOverlay,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        // Always enabled for the same reason: the rider must
                        // always be able to kill a stuck overlay service,
                        // even when our running flag is out of sync.
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Stop Overlay") }

                    if (!permissions.overlay) {
                        TextButton(onClick = actions.requestOverlayPermission) {
                            Text("Grant display-over-other-apps permission")
                        }
                    }
                }
            }


            Card(
                colors = CardDefaults.cardColors(containerColor = CardBackground),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Auto-detect rides", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "When a ride offer opens in inDrive, RideDistance reads the " +
                            "pickup and drop-off in the background and the bubble " +
                            "shows Rs/km. The panel never opens by itself — tap " +
                            "the bubble when you want pickup distance, ride " +
                            "distance and total. The ride distance " +
                            "is drawn on inDrive's map, so when it is missing " +
                            "from the screen text, one screenshot of the offer " +
                            "is read on this phone only — never stored or sent. " +
                            "Works only while the overlay is running.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedText
                    )
                    StatusRow(
                        label = "Auto-detect",
                        granted = autoDetectEnabled,
                        readyText = "Enabled",
                        neededText = "Not enabled"
                    )
                    Button(
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                )
                            } catch (_: Exception) {
                                actions.toast("Open Settings > Accessibility > Installed apps > RideDistance auto-detect")
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = RankHiveYellow, contentColor = AppBackground),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            if (autoDetectEnabled) "Open accessibility settings"
                            else "Enable auto-detect"
                        )
                    }
                    Text(
                        "In Settings: Accessibility > Installed apps > " +
                            "RideDistance auto-detect > turn ON. Then start the " +
                            "overlay and open inDrive.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedText
                    )
                }
            }

            if (autoDetectEnabled && screenshotCapable == false) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardBackground),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "⚠ Ride distance ke liye aik step baqi hai",
                            style = MaterialTheme.typography.titleMedium,
                            color = RankHiveYellow
                        )
                        Text(
                            "Auto-detect ON hai lekin screenshot permission " +
                                "purani hai, is liye Ride wala number nahi " +
                                "parha ja raha. Settings > Accessibility > " +
                                "Installed apps > RideDistance auto-detect " +
                                "ko OFF kar ke dobara ON karein.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MutedText
                        )
                        Button(
                            onClick = {
                                try {
                                    context.startActivity(
                                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    )
                                } catch (_: Exception) {
                                    actions.toast("Settings > Accessibility > Installed apps")
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RankHiveYellow,
                                contentColor = AppBackground
                            ),
                            shape = RoundedCornerShape(16.dp)
                        ) { Text("Accessibility settings kholein") }
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = CardBackground),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "Debug — last detect (${diag.updatedAt})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text("Stage: ${diag.stage}", color = MutedText,
                        style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Fare: ${diag.farePkr ?: "—"}  Pickup: " +
                            "${diag.pickupMeters?.let { (it / 1000).toString() + " km" } ?: "—"}  " +
                            "Ride: ${diag.rideMeters?.let { (it / 1000).toString() + " km" } ?: "—"} " +
                            "(${diag.rideSource})",
                        color = MutedText,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text("Screenshot: ${diag.screenshot}  Attempts: ${diag.attempts}",
                        color = MutedText, style = MaterialTheme.typography.bodyMedium)
                    Text("OCR model: ${diag.ocrModel}", color = MutedText,
                        style = MaterialTheme.typography.bodyMedium)
                    Text("OCR tokens: ${diag.ocrTokens}", color = MutedText,
                        style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Screenshot permission: " + when (screenshotCapable) {
                            true -> "OK"
                            false -> "MISSING — accessibility OFF/ON karein"
                            null -> "unknown (service off?)"
                        },
                        color = MutedText,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = CardBackground),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(18.dp)) {
                    TextButton(onClick = { showMiuiTips = !showMiuiTips }) {
                        Text("Xiaomi / MIUI background tips")
                    }
                    AnimatedVisibility(showMiuiTips) {
                        Text(PermissionHelper.MIUI_TIPS, style = MaterialTheme.typography.bodyMedium, color = MutedText)
                    }
                }
            }

            session.error?.let { ErrorBanner(it) }

            // Branding: RideDistance is a free RankHive project.
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    "A free project by RankHive",
                    color = RankHiveYellow,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium
                )
                TextButton(
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://rankhive.website/"))
                            )
                        } catch (_: Exception) {
                            actions.toast("rankhive.website")
                        }
                    }
                ) { Text("rankhive.website") }
                Text(
                    "RideDistance is a free project by RankHive. Not affiliated with inDrive.",
                    color = MutedText,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "Anonymous install counting: the app sends only a random " +
                        "install ID, app version and date so we know how many " +
                        "riders use it. No name, phone or location is sent.",
                    color = MutedText,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "Version ${UpdateManager.currentVersion}",
                    color = MutedText,
                    style = MaterialTheme.typography.bodyMedium
                )
                TextButton(
                    onClick = { UpdateManager.checkIfDue(context, force = true) },
                    enabled = !updateState.checking
                ) {
                    Text(
                        when {
                            updateState.checking -> "Checking for updates…"
                            updateState.upToDate -> "You are on the latest version ✓"
                            else -> "Check for updates"
                        }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun StatusRow(
    label: String,
    granted: Boolean,
    readyText: String = "Ready",
    neededText: String = "Needed",
    neededColor: Color = WarningAmber
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (granted) "✓" else "○",
            color = if (granted) RankHiveYellow else MutedText,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold
        )
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(
            if (granted) readyText else neededText,
            color = if (granted) RankHiveYellow else neededColor,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 4.dp)
        )
    }
}

@Composable
fun ErrorBanner(message: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF3A1F22)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(message, color = DangerRed, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(14.dp))
    }
}
