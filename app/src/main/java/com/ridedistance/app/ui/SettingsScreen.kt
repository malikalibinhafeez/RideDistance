package com.ridedistance.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.DistanceFormat
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val format by remember { SettingsRepository.distanceFormat() }
        .collectAsStateWithLifecycle(DistanceFormat.KM)
    val alpha by remember { SettingsRepository.overlayAlpha() }
        .collectAsStateWithLifecycle(SettingsRepository.DEFAULT_ALPHA)
    val bubbleSize by remember { SettingsRepository.bubbleSizeDp() }
        .collectAsStateWithLifecycle(SettingsRepository.DEFAULT_BUBBLE_SIZE_DP)
    val panelAutoOpen by remember { SettingsRepository.panelAutoOpen() }
        .collectAsStateWithLifecycle(false)

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Text("←", style = MaterialTheme.typography.titleLarge)
                }
            }
        )
    }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SettingsCard(title = "Distance") {
                Text("Distance format", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch { SettingsRepository.setDistanceFormat(DistanceFormat.KM) }
                    }) {
                        Text(if (format == DistanceFormat.KM) "✓ KM" else "KM")
                    }
                    OutlinedButton(onClick = {
                        scope.launch { SettingsRepository.setDistanceFormat(DistanceFormat.METERS) }
                    }) {
                        Text(if (format == DistanceFormat.METERS) "✓ Meters" else "Meters")
                    }
                }
            }

            SettingsCard(title = "Floating overlay") {
                Text(
                    "Panel transparency: ${(alpha * 100).roundToInt()}%",
                    fontWeight = FontWeight.SemiBold
                )
                Slider(
                    value = alpha,
                    onValueChange = { value ->
                        scope.launch { SettingsRepository.setOverlayAlpha(value) }
                    },
                    valueRange = SettingsRepository.MIN_ALPHA..SettingsRepository.MAX_ALPHA
                )
                Text(
                    "Bubble size: ${bubbleSize.roundToInt()} dp",
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Panel auto-open", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Off: tap the bubble to see numbers. " +
                                "On: panel opens by itself on a ride.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedText
                        )
                    }
                    Switch(
                        checked = panelAutoOpen,
                        onCheckedChange = { value ->
                            scope.launch {
                                SettingsRepository.setPanelAutoOpen(value)
                            }
                        }
                    )
                }
                Slider(
                    value = bubbleSize,
                    onValueChange = { value ->
                        scope.launch { SettingsRepository.setBubbleSizeDp(value) }
                    },
                    valueRange = SettingsRepository.MIN_BUBBLE_SIZE_DP..
                        SettingsRepository.MAX_BUBBLE_SIZE_DP
                )
            }

            SettingsCard(title = "About") {
                Text(
                    "RideDistance is a free project by RankHive (rankhive.website). " +
                        "It reads the pickup distance, ride distance and fare from the " +
                        "inDrive offer screen and shows the total and Rs/km. No login, " +
                        "no analytics; ride details stay in memory and are never stored " +
                        "or shared. Not affiliated with inDrive.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MutedText
                )
                TextButton(onClick = onBack) { Text("Done") }
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}
