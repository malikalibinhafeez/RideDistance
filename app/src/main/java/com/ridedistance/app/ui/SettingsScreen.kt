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
import androidx.compose.material.icons.filled.ArrowBack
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

private const val INVALID_URL_MESSAGE =
    "Enter a valid https:// URL with no spaces, ?query or #fragment."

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
    val routingUrl by remember { SettingsRepository.routingBaseUrl() }
        .collectAsStateWithLifecycle(SettingsRepository.DEFAULT_ROUTING_URL)
    val geocodingUrl by remember { SettingsRepository.geocodingBaseUrl() }
        .collectAsStateWithLifecycle(SettingsRepository.DEFAULT_GEOCODING_URL)

    // Edit a local copy, otherwise normalize-on-save would rewrite the field
    // after the first character and make typing impossible.
    var urlsEdited by remember { mutableStateOf(false) }
    var routingText by remember { mutableStateOf(routingUrl) }
    var geocodingText by remember { mutableStateOf(geocodingUrl) }
    var routingError by remember { mutableStateOf<String?>(null) }
    var geocodingError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(routingUrl) { if (!urlsEdited) routingText = routingUrl }
    LaunchedEffect(geocodingUrl) { if (!urlsEdited) geocodingText = geocodingUrl }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back")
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
                SettingSlider(
                    "Default map zoom", zoom.toString().take(4),
                    SettingsRepository.MIN_ZOOM..SettingsRepository.MAX_ZOOM, zoom
                ) { value ->
                    scope.launch { SettingsRepository.setDefaultZoom(value) }
                }
                OutlinedButton(onClick = {
                    scope.launch { toast("Cleared ${MapManager.clearTileCache()} cached tile folders") }
                }) { Text("Clear cached map data") }
            }

            SettingsCard(title = "Overlay") {
                SettingSlider(
                    "Overlay opacity", "${(alpha * 100).roundToInt()}%",
                    SettingsRepository.MIN_ALPHA..SettingsRepository.MAX_ALPHA, alpha
                ) { value ->
                    scope.launch { SettingsRepository.setOverlayAlpha(value) }
                }
                SettingSlider(
                    "Floating button size", "${bubbleSize.roundToInt()} dp",
                    SettingsRepository.MIN_BUBBLE_SIZE_DP..SettingsRepository.MAX_BUBBLE_SIZE_DP, bubbleSize
                ) { value ->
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
            }

            SettingsCard(title = "Services (advanced)") {
                OutlinedTextField(
                    value = routingText,
                    onValueChange = {
                        routingText = it
                        urlsEdited = true
                        routingError = null
                    },
                    label = { Text("OSRM base URL") },
                    singleLine = true,
                    isError = routingError != null,
                    supportingText = {
                        routingError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = geocodingText,
                    onValueChange = {
                        geocodingText = it
                        urlsEdited = true
                        geocodingError = null
                    },
                    label = { Text("Geocoding base URL") },
                    singleLine = true,
                    isError = geocodingError != null,
                    supportingText = {
                        geocodingError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        // Blank means "use the default", as before. Anything
                        // else must validate; if either URL is invalid,
                        // neither is saved.
                        val routing = SettingsRepository.validateServiceUrl(
                            routingText.ifBlank { SettingsRepository.DEFAULT_ROUTING_URL }
                        )
                        val geocoding = SettingsRepository.validateServiceUrl(
                            geocodingText.ifBlank { SettingsRepository.DEFAULT_GEOCODING_URL }
                        )
                        routingError = if (routing == null) INVALID_URL_MESSAGE else null
                        geocodingError = if (geocoding == null) INVALID_URL_MESSAGE else null
                        if (routing == null || geocoding == null) {
                            toast("Invalid service URL — nothing was saved.")
                        } else {
                            scope.launch {
                                val savedRouting = SettingsRepository.setRoutingBaseUrl(routing)
                                val savedGeocoding = SettingsRepository.setGeocodingBaseUrl(geocoding)
                                if (savedRouting && savedGeocoding) {
                                    routingText = routing
                                    geocodingText = geocoding
                                    urlsEdited = false
                                    toast("Service URLs saved.")
                                } else {
                                    toast("Invalid service URL — nothing was saved.")
                                }
                            }
                        }
                    }) { Text("Save URLs") }
                    OutlinedButton(onClick = {
                        scope.launch {
                            routingText = SettingsRepository.DEFAULT_ROUTING_URL
                            geocodingText = SettingsRepository.DEFAULT_GEOCODING_URL
                            routingError = null
                            geocodingError = null
                            SettingsRepository.setRoutingBaseUrl(routingText)
                            SettingsRepository.setGeocodingBaseUrl(geocodingText)
                            urlsEdited = false
                            toast("Default service URLs restored.")
                        }
                    }) { Text("Restore defaults") }
                }
                Text(
                    "Change these only if you host or switch providers. URLs must use https:// " +
                        "with no ?query or #fragment. Tap Save URLs to apply.",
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
            Text(valueLabel, color = RankHiveYellow, style = MaterialTheme.typography.bodyMedium)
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
