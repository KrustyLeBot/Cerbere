package app.cerbere.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch

/** How long an alarm button must be held. A pocket or a stray thumb never holds still that long. */
const val HOLD_MILLIS = 5_000

/**
 * A button that fires only after being held for [holdMillis]: a tap does nothing. The [fill] colour
 * sweeps left to right while the finger is down, and drains back if it lifts or slides off early,
 * so the user sees how far they are. Only lifting the finger aborts: the page may scroll, or the
 * finger drift off the button, and the count carries on (the stock waitForUpOrCancellation gave up
 * as soon as the list consumed the drag, so a scroll restarted the 5 s).
 *
 * Phone screen only: the car screen keeps its single tap, a driver cannot hold a button for 5 s.
 */
@Composable
fun HoldToConfirm(
    enabled: Boolean,
    color: Color,
    fill: Color,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    holdMillis: Int = HOLD_MILLIS,
    content: @Composable BoxScope.(progress: Float) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    val confirm by rememberUpdatedState(onConfirm)
    Surface(
        color = color, contentColor = contentColor, shape = MaterialTheme.shapes.large,
        modifier = modifier.clip(MaterialTheme.shapes.large)
            // No semantic onClick on purpose: it would let a single double-tap through TalkBack.
            .semantics { role = Role.Button }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val hold = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(1f, tween(holdMillis, easing = LinearEasing))
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        confirm()
                    }
                    try {
                        // Keep waiting while any finger of this gesture is down, consumed or not and
                        // wherever it is: the list scrolling under it must not count as letting go.
                        do {
                            val event = awaitPointerEvent()
                        } while (event.changes.any { it.pressed })
                    } finally {
                        // Also runs if the gesture itself is torn down (button disabled mid-hold), so
                        // a half-held press can never finish on its own afterwards.
                        val completed = !hold.isActive
                        hold.cancel()
                        scope.launch {
                            if (completed) progress.snapTo(0f) else progress.animateTo(0f, tween(250))
                        }
                    }
                }
            },
    ) {
        Box(Modifier.drawBehind {
            val p = progress.value
            if (p > 0f) drawRect(fill, size = Size(size.width * p, size.height))
        }) {
            content(progress.value)
        }
    }
}

/** "Maintenir 5 s" at rest, then the seconds left while held. */
fun holdHint(progress: Float, holdMillis: Int = HOLD_MILLIS): String {
    if (progress <= 0f) return "Maintenir ${holdMillis / 1000} s"
    val left = kotlin.math.ceil((1f - progress) * holdMillis / 1000f).toInt()
    return if (left <= 0) "OK" else "Encore $left s…"
}
