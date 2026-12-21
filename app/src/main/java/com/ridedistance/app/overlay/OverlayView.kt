package com.ridedistance.app.overlay

import android.content.Context
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.ridedistance.app.autodetect.BubbleBadge
import com.ridedistance.app.autodetect.FareParser
import com.ridedistance.app.data.RideSession
import com.ridedistance.app.data.model.DistanceFormat
import com.ridedistance.app.ui.RankHiveYellow
import com.ridedistance.app.ui.AppBackground
import com.ridedistance.app.ui.CardBackground
import com.ridedistance.app.ui.DangerRed
import com.ridedistance.app.ui.MutedText
import com.ridedistance.app.ui.RideDistanceTheme
import com.ridedistance.app.utils.FormatUtils
import kotlinx.coroutines.CancellationException
import java.util.Locale

enum class OverlayAction { TOGGLE, MINIMIZE, CLOSE }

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
        // Owners must be set on this root host view, not only on the
        // ComposeView: ComposeView.onAttachedToWindow resolves the
        // ViewTreeLifecycleOwner from its parent chain, and with the tags
        // only on the ComposeView itself the lookup fails with
        // "ViewTreeLifecycleOwner not found" the moment WindowManager
        // attaches the overlay (crash seen on Redmi 10C / MIUI, bubble
        // never appears). Set them on both to be safe.
        setViewTreeLifecycleOwner(lifecycleOwner)
        setViewTreeViewModelStoreOwner(viewModelStoreOwner)
        setViewTreeSavedStateRegistryOwner(savedStateOwner)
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

    private var destroyed = false

    fun destroy() {
        if (destroyed) return
        destroyed = true
        composeView.disposeComposition()
        lifecycleOwner.handle(Lifecycle.Event.ON_PAUSE)
        lifecycleOwner.handle(Lifecycle.Event.ON_STOP)
        lifecycleOwner.handle(Lifecycle.Event.ON_DESTROY)
        viewModelStoreOwner.viewModelStore.clear()
    }
}

@Composable
fun OverlayUi(
    expanded: Boolean,
    session: RideSession,
    format: DistanceFormat,
    alpha: Float,
    bubbleSizeDp: Float,
    onAction: (OverlayAction) -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit
) {
    RideDistanceTheme {
        if (!expanded) {
            // Bubble only: the panel opens on tap, never by itself.
            // When a ride is detected the badge under the bubble
            // shows Rs/km (or the fare) so the rider can decide
            // without opening anything.
            val badge = BubbleBadge.label(
                session.farePkr, session.totalDistanceMeters
            )
            val badgeColor = rsKmColor(
                FareParser.farePerKm(session.farePkr, session.totalDistanceMeters)
            )
            Column(
                modifier = Modifier
                    .graphicsLayer { this.alpha = alpha }
                    .dragAndTap(onDrag, onDragEnd) { onAction(OverlayAction.TOGGLE) },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(bubbleSizeDp.dp)
                        .clip(CircleShape)
                        .background(RankHiveYellow),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_launcher),
                        contentDescription = "Open RideDistance",
                        tint = AppBackground,
                        modifier = Modifier.size((bubbleSizeDp * 0.55f).dp)
                    )
                }
                if (session.preferredAreaMatch != null) {
                    Text(
                        "\u2605 Apna Area",
                        color = AppBackground,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .background(RankHiveYellow, RoundedCornerShape(8.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                if (badge != null) {
                    Text(
                        badge,
                        color = badgeColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .background(AppBackground, RoundedCornerShape(8.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .width(264.dp)
                    .graphicsLayer { this.alpha = alpha }
                    .background(CardBackground, RoundedCornerShape(16.dp))
                    .padding(10.dp)
            ) {
                // The drag/tap area is the title side only, NOT the whole
                // row: with dragAndTap on the Row, a tap on ✕ also reached
                // the row gesture and fired MINIMIZE as well as CLOSE.
                // Now ✕ only closes and the title area only minimizes.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .dragAndTap(onDrag, onDragEnd) { onAction(OverlayAction.MINIMIZE) }
                            .padding(vertical = 6.dp)
                    ) {
                        Text("RideDistance", fontWeight = FontWeight.Bold, color = RankHiveYellow)
                    }
                    // Corner cross: hides the bubble completely
                    // (stops the overlay). Kept far from Minimize
                    // at the bottom so it is not tapped by mistake;
                    // 48dp tap target, visually just a cross.
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clickable { onAction(OverlayAction.CLOSE) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", color = MutedText, fontSize = 18.sp)
                    }
                }


                // Simple panel, like other driver-helper apps: the
                // numbers big, addresses small, no action buttons.
                AddressLine("Pickup", session.pickupLabel)
                AddressLine("Drop-off", session.dropoffLabel)
                session.preferredAreaMatch?.let { area ->
                    Text(
                        "\u2605 Apna Area: $area",
                        color = RankHiveYellow,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                DistanceRow("Pickup", FormatUtils.formatDistance(session.pickupDistanceMeters, format))
                DistanceRow("Ride", FormatUtils.formatDistance(session.dropoffDistanceMeters, format))
                DistanceRow("Total", FormatUtils.formatDistance(session.totalDistanceMeters, format), highlight = true)
                session.farePkr?.let { fare ->
                    DistanceRow("Fare", "PKR $fare")
                }
                FareParser.farePerKm(session.farePkr, session.totalDistanceMeters)?.let { perKm ->
                    DistanceRow(
                        "Rs/km",
                        String.format(Locale.US, "%.1f", perKm),
                        highlight = true,
                        valueColor = rsKmColor(perKm)
                    )
                }

                session.message?.let { messageText ->
                    Text(messageText, color = MutedText, fontSize = 10.sp, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
                }

                session.error?.let { errorText ->
                    Text(errorText, color = DangerRed, fontSize = 10.sp, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
                }

                // One big full-width Minimize: the only bottom
                // button, so there is no Close next to it to tap
                // by mistake. Closing is the corner cross above.
                SmallOutlined(
                    "Minimize",
                    Modifier.fillMaxWidth().padding(top = 10.dp).height(56.dp)
                ) { onAction(OverlayAction.MINIMIZE) }

                Text(
                    "Free by RankHive",
                    color = RankHiveYellow.copy(alpha = 0.75f),
                    fontSize = 10.sp,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun AddressLine(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Text(
        "$label: $value",
        color = MutedText,
        fontSize = 10.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 3.dp)
    )
}

@Composable
private fun DistanceRow(
    label: String,
    value: String,
    highlight: Boolean = false,
    valueColor: Color? = null
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = MutedText, fontSize = 13.sp)
        Text(
            value,
            color = valueColor ?: if (highlight) RankHiveYellow else Color.White,
            fontWeight = if (highlight) FontWeight.Bold else FontWeight.SemiBold,
            fontSize = if (highlight) 20.sp else 16.sp
        )
    }
}

@Composable
private fun SmallOutlined(text: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(12.dp)) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Drag-or-tap for the bubble and the panel header. Movement below the
 * system touch slop is a tap; past it, drag deltas are reported as floats
 * (the service accumulates them, so sub-pixel motion is not truncated).
 * When the slop is first crossed the full accumulated offset is sent, so
 * the overlay does not lag behind the finger by the slop distance.
 * [onDragEnd] fires exactly once after a drag finishes — on release or on
 * cancellation — so the caller can persist the final position then, and
 * only then. A cancelled gesture never fires [onTap].
 *
 * pointerInput(Unit) on purpose: the callbacks capture the service, and
 * keying on the lambdas would restart (cancel) the detector whenever a
 * recomposition creates new lambda instances, possibly mid-drag.
 */
private fun Modifier.dragAndTap(
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onTap: () -> Unit
) = pointerInput(Unit) {
    val touchSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Initial)
        var total = Offset.Zero
        var dragging = false
        var canceled = false
        var dragEndFired = false
        fun finishDrag() {
            if (dragging && !dragEndFired) {
                dragEndFired = true
                onDragEnd()
            }
        }
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    // Pointer vanished without an up: treat as cancellation.
                    canceled = true
                    break
                }
                if (event.changes.any { it.id != down.id && it.pressed }) {
                    // A second finger landed: not a tap, stop dragging.
                    canceled = true
                    break
                }
                val delta = change.position - change.previousPosition
                total += delta
                if (!dragging && total.getDistance() > touchSlop) {
                    dragging = true
                    onDrag(total.x, total.y)
                } else if (dragging && delta != Offset.Zero) {
                    onDrag(delta.x, delta.y)
                }
                if (dragging) change.consume()
                if (!change.pressed) break
            }
        } catch (e: CancellationException) {
            // System/parent cancelled the gesture (e.g. ACTION_CANCEL,
            // window losing the touch stream). Persist a drag in progress,
            // but never report it as a tap.
            finishDrag()
            throw e
        }
        finishDrag()
        if (!dragging && !canceled) onTap()
    }
}

/**
 * Rs/km is always shown in plain RankHive yellow (Malik asked for a
 * simple display with no good/bad colour cue, 2026-12-18).
 */
private fun rsKmColor(@Suppress("UNUSED_PARAMETER") perKm: Double?): Color =
    RankHiveYellow
