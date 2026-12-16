package com.ridedistance.app.capture

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.model.MapTarget
import com.ridedistance.app.data.model.Place
import com.ridedistance.app.ui.RankHiveYellow
import com.ridedistance.app.ui.CardBackground
import com.ridedistance.app.ui.ErrorBanner
import com.ridedistance.app.ui.MutedText
import com.ridedistance.app.ui.WarningAmber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureReviewScreen(viewModel: CaptureReviewViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val ocr by RideSessionRepository.pendingOcr.collectAsStateWithLifecycle()

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Confirm locations") },
            navigationIcon = {
                IconButton(onClick = onClose) {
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
            Card(colors = CardDefaults.cardColors(containerColor = CardBackground), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Detected from screen", style = MaterialTheme.typography.titleMedium)
                    Text(ui.message ?: ocr?.confidenceNote.orEmpty(), color = WarningAmber, style = MaterialTheme.typography.bodyMedium)
                    if (!ocr?.allText.isNullOrEmpty()) {
                        Text("Extracted text (local OCR):", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                        ocr?.allText?.take(12)?.forEach { line ->
                            Text("• $line", style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                        }
                    }
                    if (!ocr?.candidates.isNullOrEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ocr?.candidates?.forEach { candidate ->
                                AssistChip(
                                    onClick = { viewModel.setQuery(ui.activeTarget, candidate) },
                                    label = { Text(candidate.take(42), maxLines = 1) }
                                )
                            }
                        }
                        Text("Tap a suggestion to put it into the selected address box.", color = MutedText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            AddressEditor(
                title = "Pickup",
                target = MapTarget.PICKUP,
                query = ui.pickupQuery,
                results = ui.pickupResults,
                selected = ui.selectedPickup,
                active = ui.activeTarget == MapTarget.PICKUP,
                onActivate = { viewModel.setActiveTarget(MapTarget.PICKUP) },
                onQueryChange = { viewModel.setQuery(MapTarget.PICKUP, it) },
                onSearch = { viewModel.search(MapTarget.PICKUP) },
                onSelect = { viewModel.select(MapTarget.PICKUP, it) }
            )

            AddressEditor(
                title = "Drop-off",
                target = MapTarget.DROPOFF,
                query = ui.dropoffQuery,
                results = ui.dropoffResults,
                selected = ui.selectedDropoff,
                active = ui.activeTarget == MapTarget.DROPOFF,
                onActivate = { viewModel.setActiveTarget(MapTarget.DROPOFF) },
                onQueryChange = { viewModel.setQuery(MapTarget.DROPOFF, it) },
                onSearch = { viewModel.search(MapTarget.DROPOFF) },
                onSelect = { viewModel.select(MapTarget.DROPOFF, it) }
            )

            ui.error?.let { ErrorBanner(it) }

            Button(
                onClick = { viewModel.confirm(context) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !ui.isSearching
            ) { Text(if (ui.isSearching) "Looking up addresses…" else "Confirm & calculate road distance") }

            OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text("Cancel — use map instead")
            }
        }
    }
}

@Composable
private fun AddressEditor(
    title: String,
    target: MapTarget,
    query: String,
    results: List<Place>,
    selected: Place?,
    active: Boolean,
    onActivate: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSelect: (Place) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = if (active) CardBackground else CardBackground.copy(alpha = 0.72f)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (selected != null) "$title ✓" else title,
                style = MaterialTheme.typography.titleMedium,
                color = if (selected != null) RankHiveYellow else MaterialTheme.colorScheme.onSurface
            )
            OutlinedTextField(
                value = query,
                onValueChange = {
                    onActivate()
                    onQueryChange(it)
                },
                label = { Text("$title address / area / landmark") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = {
                    onActivate()
                    onSearch()
                }) { Text("Search matches") }
                if (selected != null) {
                    Text("Selected: ${selected.displayName}", color = RankHiveYellow, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                }
            }
            results.take(5).forEach { place ->
                OutlinedButton(onClick = { onSelect(place) }, modifier = Modifier.fillMaxWidth()) {
                    Text(place.name + place.subtitle.let { if (it.isBlank()) "" else " — $it" }, maxLines = 2)
                }
            }
            if (results.isEmpty() && query.length >= 3) {
                Text("Confirm the text or search to see possible matches.", color = MutedText, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
