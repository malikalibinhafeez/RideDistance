package com.ridedistance.app.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.ridedistance.app.R
import com.ridedistance.app.data.RideSession
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.data.model.Coordinate
import com.ridedistance.app.data.model.MapTarget
import com.ridedistance.app.data.model.Place
import com.ridedistance.app.utils.FormatUtils
import kotlinx.coroutines.delay
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

private class MapHolder {
    var mapView: MapView? = null
    var lastCenterKey: String = ""
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(navController: NavController, actions: AppActions) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val viewModel: MapViewModel = viewModel()
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val session by RideSessionRepository.session.collectAsStateWithLifecycle()
    val format by remember { SettingsRepository.distanceFormat() }
        .collectAsStateWithLifecycle(com.ridedistance.app.data.model.DistanceFormat.KM)
    val zoom by remember { SettingsRepository.defaultZoom() }.collectAsStateWithLifecycle(15f)
    val holder = remember { MapHolder() }
    val currentTarget by rememberUpdatedState(ui.target)

    LaunchedEffect(ui.query) {
        if (ui.query.trim().length >= 3) {
            delay(650L)
            viewModel.search()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> holder.mapView?.onResume()
                Lifecycle.Event.ON_PAUSE -> holder.mapView?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            holder.mapView?.onDetach()
            holder.mapView = null
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Manual map & distance") },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                }
            }
        )
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            AndroidMapView(
                holder = holder,
                viewModel = viewModel,
                context = context,
                session = session,
                zoom = zoom,
                currentTarget = currentTarget
            )

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CardBackground.copy(alpha = 0.94f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .fillMaxWidth(0.92f)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TargetChip("Pickup", ui.target == MapTarget.PICKUP) { viewModel.setTarget(MapTarget.PICKUP) }
                        TargetChip("Drop-off", ui.target == MapTarget.DROPOFF) { viewModel.setTarget(MapTarget.DROPOFF) }
                    }
                    OutlinedTextField(
                        value = ui.query,
                        onValueChange = viewModel::setQuery,
                        label = { Text(if (ui.target == MapTarget.PICKUP) "Search pickup area / road" else "Search drop-off area / road") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    AnimatedVisibility(ui.results.isNotEmpty() || ui.searchMessage != null) {
                        Card(colors = CardDefaults.cardColors(containerColor = CardBackground), modifier = Modifier.fillMaxWidth()) {
                            LazyColumn(Modifier.padding(4.dp).heightIn(max = 190.dp)) {
                                ui.searchMessage?.let {
                                    item { Text(it, color = WarningAmber, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp)) }
                                }
                                items(ui.results) { place ->
                                    TextButton(onClick = { viewModel.selectResult(place) }, modifier = Modifier.fillMaxWidth()) {
                                        Text(place.name + place.subtitle.let { if (it.isBlank()) "" else " — $it" }, maxLines = 2)
                                    }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { viewModel.useGpsAsPickup(context) }) { Text("GPS → pickup") }
                        OutlinedButton(onClick = { holder.mapView?.controller?.setZoom(zoom.toDouble()) }) { Text("Default zoom") }
                    }
                    ui.gpsMessage?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MutedText)
                    }
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = { holder.mapView?.controller?.zoomIn() },
                    modifier = Modifier.size(44.dp),
                    contentPadding = PaddingValues(0.dp),
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                        containerColor = CardBackground.copy(alpha = 0.92f)
                    )
                ) { Text("+") }
                OutlinedButton(
                    onClick = { holder.mapView?.controller?.zoomOut() },
                    modifier = Modifier.size(44.dp),
                    contentPadding = PaddingValues(0.dp),
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                        containerColor = CardBackground.copy(alpha = 0.92f)
                    )
                ) { Text("−") }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = CardBackground.copy(alpha = 0.95f)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 12.dp, end = 68.dp)
                    .fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Tap map or drag markers to adjust", style = MaterialTheme.typography.bodyMedium, color = MutedText)
                    Text("Pickup: ${session.pickup?.displayName ?: "not set"}", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    Text("Drop-off: ${session.dropoff?.displayName ?: "not set"}", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    Text("Pickup distance  ${FormatUtils.formatDistance(session.pickupDistanceMeters, format)}", fontWeight = FontWeight.SemiBold)
                    Text("Drop-off distance  ${FormatUtils.formatDistance(session.dropoffDistanceMeters, format)}", fontWeight = FontWeight.SemiBold)
                    Text("Total  ${FormatUtils.formatDistance(session.totalDistanceMeters, format)}", color = AccentGreen, fontWeight = FontWeight.Bold)
                    Button(
                        onClick = { viewModel.calculate(context) },
                        enabled = !session.isCalculating,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (session.isCalculating) "Calculating…" else "Calculate road distance")
                    }
                    TextButton(onClick = viewModel::clearRide) { Text("Clear locations") }
                    Text("© OpenStreetMap contributors • OSRM driving profile", style = MaterialTheme.typography.bodyMedium, color = MutedText)
                }
            }

            session.error?.let {
                Card(
                    colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color(0xFF3A1F22)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(it, color = DangerRed, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = viewModel::dismissError) { Text("Dismiss") }
                    }
                }
            }
        }
    }
}

@Composable
private fun TargetChip(label: String, selected: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick) {
        Text(if (selected) "● $label" else label, color = if (selected) AccentGreen else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun AndroidMapView(
    holder: MapHolder,
    viewModel: MapViewModel,
    context: Context,
    session: RideSession,
    zoom: Float,
    currentTarget: MapTarget
) {
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            MapView(ctx).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                controller.setZoom(zoom.toDouble())
                controller.setCenter(GeoPoint(31.54, 74.34))
                overlays.add(MapEventsOverlay(object : MapEventsReceiver {
                    override fun singleTapConfirmedHelper(point: GeoPoint?): Boolean {
                        if (point != null) {
                            viewModel.onMapTap(
                                Coordinate(point.latitude, point.longitude),
                                currentTarget,
                                context
                            )
                        }
                        return true
                    }

                    override fun longPressHelper(point: GeoPoint?): Boolean = false
                }))
                holder.mapView = this
                onResume()
            }
        },
        update = { mapView -> syncMapOverlays(mapView, holder, viewModel, context, session, zoom) },
        modifier = Modifier.fillMaxSize()
    )
}

private fun syncMapOverlays(
    mapView: MapView,
    holder: MapHolder,
    viewModel: MapViewModel,
    context: Context,
    session: RideSession,
    zoom: Float
) {
    val stale = mapView.overlays.filter { it is Marker || it is Polyline }
    stale.forEach { mapView.overlays.remove(it) }

    session.rider?.let { fix ->
        mapView.overlays.add(marker(mapView, GeoPoint(fix.latitude, fix.longitude), "You (GPS)", R.drawable.ic_marker_current, null))
    }
    session.pickup?.let { place ->
        val mark = marker(mapView, GeoPoint(place.latitude, place.longitude), "Pickup: ${place.displayName}", R.drawable.ic_marker_pickup) { point ->
            viewModel.onMarkerDragged(point, MapTarget.PICKUP, context)
        }
        mapView.overlays.add(mark)
    }
    session.dropoff?.let { place ->
        val mark = marker(mapView, GeoPoint(place.latitude, place.longitude), "Drop-off: ${place.displayName}", R.drawable.ic_marker_dropoff) { point ->
            viewModel.onMarkerDragged(point, MapTarget.DROPOFF, context)
        }
        mapView.overlays.add(mark)
    }

    val routeGeoPoints = if (session.routePoints.size >= 2) {
        session.routePoints.map { GeoPoint(it.latitude, it.longitude) }.also { points ->
            val line = Polyline(mapView)
            line.setPoints(points)
            line.setColor(AccentGreen.toArgb())
            line.setWidth(8f)
            mapView.overlays.add(line)
        }
    } else {
        emptyList()
    }

    val center = session.dropoff ?: session.pickup ?: session.rider?.let {
        Place(name = "You", address = "", latitude = it.latitude, longitude = it.longitude)
    }
    val key = listOf(
        center?.latitude?.toString(),
        center?.longitude?.toString(),
        routeGeoPoints.size.toString(),
        routeGeoPoints.firstOrNull()?.toString(),
        routeGeoPoints.lastOrNull()?.toString(),
        zoom.toString()
    ).joinToString("|")
    if (holder.lastCenterKey != key) {
        if (routeGeoPoints.size >= 2) {
            val box = BoundingBox.fromGeoPoints(routeGeoPoints)
            if (mapView.width > 0 && mapView.height > 0) {
                mapView.zoomToBoundingBox(box, true, 96)
            } else {
                mapView.post {
                    if (mapView.width > 0 && mapView.height > 0) {
                        mapView.zoomToBoundingBox(box, true, 96)
                    }
                }
            }
            holder.lastCenterKey = key
        } else if (center != null) {
            mapView.controller.setCenter(GeoPoint(center.latitude, center.longitude))
            mapView.controller.setZoom(zoom.toDouble())
            holder.lastCenterKey = key
        }
    }
    mapView.invalidate()
}

private fun marker(
    mapView: MapView,
    point: GeoPoint,
    title: String,
    iconRes: Int,
    onDragged: ((Coordinate) -> Unit)? = null
): Marker = Marker(mapView).apply {
    position = point
    this.title = title
    icon = androidx.core.content.ContextCompat.getDrawable(mapView.context, iconRes)
    isDraggable = onDragged != null
    if (onDragged != null) {
        setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
            override fun onMarkerDragStart(marker: Marker?) = Unit
            override fun onMarkerDrag(marker: Marker?) = Unit
            override fun onMarkerDragEnd(marker: Marker?) {
                marker?.position?.let { dragged ->
                    onDragged(Coordinate(dragged.latitude, dragged.longitude))
                }
            }
        })
    }
}
