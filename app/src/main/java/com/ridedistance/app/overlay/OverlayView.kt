package com.ridedistance.app.overlay

import android.content.Context
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.ridedistance.app.R
import com.ridedistance.app.data.RideSession
import com.ridedistance.app.data.model.DistanceFormat
import com.ridedistance.app.ui.AccentGreen
import com.ridedistance.app.ui.AppBackground
import com.ridedistance.app.ui.CardBackground
import com.ridedistance.app.ui.DangerRed
import com.ridedistance.app.ui.MutedText
import com.ridedistance.app.ui.RideDistanceTheme
import com.ridedistance.app.utils.FormatUtils

enum class OverlayAction { TOGGLE, CAPTURE, CALCULATE, MANUAL, MAP, MINIMIZE, CLOSE }

/**
 * Hosts a ComposeView in a normal FrameLayout. ComposeView itself is final, and
 * a Service has no LifecycleOwner, so this supplies the minimal tree owners that
 * Compose requires.
 */
class OverlayViewHost(context: Context) : FrameLayout(context) {
    private val lifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun handle(event: Lifecycle.Event) = registry.handleLifecycleEvent(event)
    }

    private val viewModelStoreOwner = object : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }

    private val savedStateOwner = object : SavedStateRegistryOwner {
        private val controller = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = lifecycleOwner.lifecycle
        override val savedStateRegistry get() = controller.savedStateRegistry
        fun restore() = controller.performRestore(null)
    }

    private val composeView = ComposeView(context)

    init {
        composeView.setViewTreeLifecycleOwner(lifecycleOwner)
        composeView.setViewTreeViewModelStoreOwner(viewModelStoreOwner)
        composeView.setViewTreeSavedStateRegistryOwner(savedStateOwner)
        addView(composeView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        savedStateOwner.restore()
        lifecycleOwner.handle(Lifecycle.Event.ON_CREATE)
        lifecycleOwner.handle(Lifecycle.Event.ON_START)
        lifecycleOwner.handle(Lifecycle.Event.ON_RESUME)
    }

    fun setOverlayContent(content: @Composable () -> Unit) {
        composeView.setContent(content)
    }

    fun destroy() {
        lifecycleOwner.handle(Lifecycle.Event.ON_PAUSE)
        lifecycleOwner.handle(Lifecycle.Event.ON_STOP)
        lifecycleOwner.handle(Lifecycle.Event.ON_DESTROY)
        viewModelStoreOwner.viewModelStore.clear()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OverlayUi(
    expanded: Boolean,
    session: RideSession,
    format: DistanceFormat,
    alpha: Float,
    bubbleSizeDp: Float,
    onAction: (OverlayAction) -> Unit,
    onDrag: (Float, Float) -> Unit
) {
    RideDistanceTheme {
        if (!expanded) {
            Box(
                modifier = Modifier
                    .size(bubbleSizeDp.dp)
                    .graphicsLayer { this.alpha = alpha }
                    .clip(CircleShape)
                    .background(AccentGreen)
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount.x, dragAmount.y)
                        }
                    }
                    .combinedClickable(
                        onClick = { onAction(OverlayAction.CAPTURE) },
                        onLongClick = { onAction(OverlayAction.TOGGLE) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_launcher),
                    contentDescription = "Read the current ride. Hold to open the panel.",
                    tint = AppBackground,
                    modifier = Modifier.size((bubbleSizeDp * 0.55f).dp)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .width(296.dp)
                    .graphicsLayer { this.alpha = alpha }
                    .background(CardBackground, RoundedCornerShape(18.dp))
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "RideDistance",
                        fontWeight = FontWeight.Bold,
                        color = AccentGreen,
                        modifier = Modifier
                            .weight(1f)
                            .dragAndTap(onDrag) { onAction(OverlayAction.MINIMIZE) }
                            .padding(vertical = 2.dp)
                    )
                    Text(
                        "✕",
                        color = MutedText,
                        modifier = Modifier
                            .clickable { onAction(OverlayAction.CLOSE) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                if (session.demoMode) {
                    Text("DEMO — sample locations", color = DangerRed, fontSize = 11.sp)
                }

                AddressLine("Pickup", session.pickup?.displayName)
                AddressLine("Drop-off", session.dropoff?.displayName)

                DistanceRow("Pickup Distance", FormatUtils.formatDistance(session.pickupDistanceMeters, format))
                DistanceRow("Drop-off Distance", FormatUtils.formatDistance(session.dropoffDistanceMeters, format))
                DistanceRow("Total Distance", FormatUtils.formatDistance(session.totalDistanceMeters, format), highlight = true)

                session.error?.let { errorText ->
                    Text(
                        errorText,
                        color = DangerRed,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                } ?: session.message?.let { infoText ->
                    Text(
                        infoText,
                        color = MutedText,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("Read ride & calculate", Modifier.weight(1f)) { onAction(OverlayAction.CAPTURE) }
                    SmallButton("Manual Edit", Modifier.weight(1f)) { onAction(OverlayAction.MANUAL) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(
                        text = if (session.isCalculating) "Calculating…" else "Calculate",
                        modifier = Modifier.weight(1f),
                        enabled = !session.isCalculating
                    ) { onAction(OverlayAction.CALCULATE) }
                    SmallButton("Show Route", Modifier.weight(1f)) { onAction(OverlayAction.MAP) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallOutlined("Minimize", Modifier.weight(1f)) { onAction(OverlayAction.MINIMIZE) }
                    SmallOutlined("Close", Modifier.weight(1f)) { onAction(OverlayAction.CLOSE) }
                }
            }
        }
    }
}

@Composable
private fun AddressLine(label: String, value: String?) {
    Text(
        "$label: ${value ?: "not set"}",
        color = if (value == null) MutedText else Color.White,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun DistanceRow(label: String, value: String, highlight: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = MutedText, fontSize = 12.sp)
        Text(
            value,
            color = if (highlight) AccentGreen else Color.White,
            fontWeight = if (highlight) FontWeight.Bold else FontWeight.SemiBold,
            fontSize = if (highlight) 18.sp else 15.sp
        )
    }
}

@Composable
private fun SmallButton(
    text: String,
    modifier: Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(38.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = AppBackground),
        shape = RoundedCornerShape(10.dp)
    ) { Text(text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
private fun SmallOutlined(text: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        shape = RoundedCornerShape(10.dp)
    ) {
        Text(text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun Modifier.dragAndTap(onDrag: (Float, Float) -> Unit, onTap: () -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var total = Offset.Zero
        var moved = false
        var stillPressed = true
        while (stillPressed) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null) {
                stillPressed = false
                continue
            }
            val delta = change.position - change.previousPosition
            total += delta
            if (!moved && total.getDistance() > 6f) moved = true
            if (moved) {
                onDrag(delta.x, delta.y)
                change.consume()
            }
            stillPressed = event.changes.any { it.pressed }
        }
        if (!moved) onTap()
    }
}
