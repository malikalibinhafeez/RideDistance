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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.DistanceFormat
import com.ridedistance.app.maps.MapManager
import com.ridedistance.app.utils.ErrorMessages
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(navController: NavController, toast: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val format by remember { SettingsRepository.distanceFormat() }.collectAsStateWithLifecycle(DistanceFormat.KM)
    val zoom by remember { SettingsRepository.defaultZoom() }.collectAsStateWithLifecycle(15f)
    val alpha by remember { SettingsRepository.overlayAlpha() }.collectAsStateWithLifecycle(0.94f)
    val bubbleSize by remember { SettingsRepository.bubbleSizeDp() }.collectAsStateWithLifecycle(56f)
    val ocrEnabled by remember { SettingsRepository.ocrEnabled() }.collectAsStateWithLifecycle(true)
    val gpsEnabled by remember { SettingsRepository.gpsEnabled() }.collectAsStateWithLifecycle(true)
    val autoCalculate by remember { SettingsRepository.autoCalculate() }.collectAsStateWithLifecycle(true)
    val routingUrl by remember { SettingsRepository.routingBaseUrl() }
        .collectAsStateWithLifecycle("https://router.project-osrm.org/")
    val geocodingUrl by remember { SettingsRepository.geocodingBaseUrl() }
        .collectAsStateWithLifecycle("https://nominatim.openstreetmap.org/")

    // Edit a local copy, otherwise normalize-on-save would rewrite the field
    // after the first character and make typing impossible.
    var urlsEdited by remember { mutableStateOf(false) }
    var routingText by remember { mutableStateOf(routingUrl) }
    var geocodingText by remember { mutableStateOf(geocodingUrl) }
    LaunchedEffect(routingUrl) { if (!urlsEdited) routingText = routingUrl }
    LaunchedEffect(geocodingUrl) { if (!urlsEdited) geocodingText = geocodingUrl }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
                    OutlinedButton(onClick = { scope.launch { SettingsRepository.setDistanceFormat(DistanceFormat.KM) } }) {
                        Text(if (format == DistanceFormat.KM) "✓ KM" else "KM")
                    }
                    OutlinedButton(onClick = { scope.launch { SettingsRepository.setDistanceFormat(DistanceFormat.METERS) } }) {
                        Text(if (format == DistanceFormat.METERS) "✓ Meters" else "Meters")
                    }
                }
                Text("KM mode still shows meters below 1 KM.", style = MaterialTheme.typography.bodyMedium, color = MutedText)
            }

            SettingsCard(title = "Map") {
                SettingSlider("Default map zoom", zoom.toString().take(4), 12f..18f, zoom) { value ->
                    scope.launch { SettingsRepository.setDefaultZoom(value) }
                }
                OutlinedButton(onClick = {
                    scope.launch { toast("Cleared ${MapManager.clearTileCache()} cached tile folders") }
                }) { Text("Clear cached map data") }
            }

            SettingsCard(title = "Overlay") {
                SettingSlider("Overlay opacity", "${(alpha * 100).roundToInt()}%", 0.5f..1f, alpha) { value ->
                    scope.launch { SettingsRepository.setOverlayAlpha(value) }
                }
                SettingSlider("Floating button size", "${bubbleSize.roundToInt()} dp", 48f..80f, bubbleSize) { value ->
                    scope.launch { SettingsRepository.setBubbleSizeDp(value) }
                }
                Text(
                    "Changes apply to the running overlay immediately. If the bubble sits near an edge, drag it back on screen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MutedText
                )
            }

            SettingsCard(title = "Features") {
                SettingSwitch("Enable OCR", ocrEnabled) { scope.launch { SettingsRepository.setOcrEnabled(it) } }
                SettingSwitch("Enable GPS for pickup distance", gpsEnabled) { scope.launch { SettingsRepository.setGpsEnabled(it) } }
                SettingSwitch("Auto-calculate after reading", autoCalculate) {
                    scope.launch { SettingsRepository.setAutoCalculate(it) }
                }
                Text(
                    "When both detected addresses have one clear match, the distance is calculated " +
                        "immediately. Otherwise the confirmation screen opens.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MutedText
                )
            }

            SettingsCard(title = "Services (advanced)") {
                OutlinedTextField(
                    value = routingText,
                    onValueChange = {
                        routingText = it
                        urlsEdited = true
                    },
                    label = { Text("OSRM base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = geocodingText,
                    onValueChange = {
                        geocodingText = it
                        urlsEdited = true
                    },
                    label = { Text("Geocoding base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val normalizedRouting = if (routingText.isBlank()) {
                                SettingsRepository.DEFAULT_ROUTING_URL
                            } else {
                                SettingsRepository.validateAndNormalizeHttpsUrl(routingText)
                            }
                            val normalizedGeocoding = if (geocodingText.isBlank()) {
                                SettingsRepository.DEFAULT_GEOCODING_URL
                            } else {
                                SettingsRepository.validateAndNormalizeHttpsUrl(geocodingText)
                            }
                            if (normalizedRouting == null || normalizedGeocoding == null) {
                                toast("Enter a valid HTTPS URL (plain http:// is blocked).")
                                return@launch
                            }
                            routingText = normalizedRouting
                            geocodingText = normalizedGeocoding
                            SettingsRepository.setRoutingBaseUrl(normalizedRouting)
                            SettingsRepository.setGeocodingBaseUrl(normalizedGeocoding)
                            urlsEdited = false
                            toast("Service URLs saved.")
                        }
                    }) { Text("Save URLs") }
                    OutlinedButton(onClick = {
                        scope.launch {
                            routingText = SettingsRepository.DEFAULT_ROUTING_URL
                            geocodingText = SettingsRepository.DEFAULT_GEOCODING_URL
                            SettingsRepository.setRoutingBaseUrl(routingText)
                            SettingsRepository.setGeocodingBaseUrl(geocodingText)
                            urlsEdited = false
                            toast("Default service URLs restored.")
                        }
                    }) { Text("Restore defaults") }
                }
                Text(
                    "Change these only if you host or switch providers. Tap Save URLs to apply.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MutedText
                )
            }

            SettingsCard(title = "About") {
                Text(ErrorMessages.APP_INFO, style = MaterialTheme.typography.bodyMedium, color = MutedText)
                TextButton(onClick = { navController.popBackStack() }) { Text("Done") }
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
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

@Composable
private fun SettingSlider(
    label: String,
    valueLabel: String,
    range: ClosedFloatingPointRange<Float>,
    value: Float,
    onChange: (Float) -> Unit
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(valueLabel, color = AccentGreen, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
