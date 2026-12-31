package io.github.pahwaranger.podcasts.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.pahwaranger.podcasts.R
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How far to swipe before letting go does something. The phone ticks when you get there. */
private val FAR_ENOUGH = 96.dp

/** A quick flick counts sooner. The speed is for a second. */
private val FLICK = 24.dp
private val FLICK_SPEED = 600.dp

/** What letting go would do. */
private enum class Swipe { QUEUE, REMOVE }

/**
 * A row of the inbox. Swiping it right slides it away and calls [onQueue], which adds it to the queue. If it is [queued]
 * already, that takes it out of the queue, and the row slides back. Swiping it left slides it away and calls [onRemove].
 */
@Composable
fun SwipeRow(queued: Boolean, onQueue: () -> Unit, onRemove: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var offset by remember { mutableFloatStateOf(0f) }
    var sliding by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    var width by remember { mutableIntStateOf(0) }
    // As it was when the swipe began, because what is behind the row still shows while it slides back.
    var wasQueued by remember { mutableStateOf(queued) }
    var armed by remember { mutableStateOf<Swipe?>(null) }
    val nowQueued by rememberUpdatedState(queued)
    val queue by rememberUpdatedState(onQueue)
    val remove by rememberUpdatedState(onRemove)

    fun reached(distance: Float) = when {
        abs(distance) < with(density) { FAR_ENOUGH.toPx() } -> null
        distance > 0 -> Swipe.QUEUE
        else -> Swipe.REMOVE
    }

    fun letGo(speed: Float): Swipe? {
        val at = offset
        val flicked = with(density) { abs(at) >= FLICK.toPx() && abs(speed) >= FLICK_SPEED.toPx() }
        return when {
            !flicked -> reached(at)
            // Flicking it back where it came from calls the swipe off.
            at > 0 != speed > 0 -> null
            else -> if (at > 0) Swipe.QUEUE else Swipe.REMOVE
        }
    }

    suspend fun slideTo(target: Float) = animate(offset, target) { to, _ -> offset = to }

    Box(
        modifier.fillMaxWidth().clipToBounds().onSizeChanged { width = it.width }.draggable(
            rememberDraggableState { by ->
                offset = (offset + by).coerceIn(-width.toFloat(), width.toFloat())
                val now = reached(offset)
                if (now != null && now != armed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                armed = now
            },
            Orientation.Horizontal,
            onDragStarted = {
                sliding?.cancel()
                if (offset == 0f) wasQueued = nowQueued
                armed = reached(offset)
            },
            onDragStopped = { speed ->
                val swipe = letGo(speed)
                val stays = swipe == null || swipe == Swipe.QUEUE && wasQueued
                if (swipe != null && stays) queue()
                sliding = scope.launch {
                    if (stays) return@launch slideTo(0f)
                    // Also if it scrolls out of sight before it has slid away.
                    if (swipe == Swipe.QUEUE) try { slideTo(width.toFloat()) } finally { queue() }
                    else try { slideTo(-width.toFloat()) } finally { remove() }
                }
            },
        ),
    ) {
        if (offset != 0f) Behind(offset > 0, wasQueued, Modifier.matchParentSize())
        Box(Modifier.absoluteOffset { IntOffset(offset.roundToInt(), 0) }.background(MaterialTheme.colorScheme.surface)) { content() }
    }
}

/** Says what the swipe does, on the side that the row leaves free. */
@Composable
private fun Behind(right: Boolean, queued: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    when {
        !right -> Side(R.drawable.ic_close, R.string.swipe_remove, colors.surfaceContainerHighest, colors.onSurface, false, modifier)
        queued -> Side(R.drawable.ic_playlist_remove, R.string.menu_unqueue, colors.surfaceContainerHighest, colors.onSurface, true, modifier)
        else -> Side(R.drawable.ic_playlist_add, R.string.menu_queue, doneColor, colors.surface, true, modifier)
    }
}

@Composable
private fun Side(@DrawableRes icon: Int, @StringRes label: Int, color: Color, ink: Color, onLeft: Boolean, modifier: Modifier) = Row(
    modifier.background(color).padding(horizontal = 24.dp).clearAndSetSemantics { },
    if (onLeft) Arrangement.Absolute.Left else Arrangement.Absolute.Right, Alignment.CenterVertically,
) {
    val words = @Composable { Text(stringResource(label), color = ink, style = MaterialTheme.typography.labelLarge) }
    if (!onLeft) words()
    Icon(painterResource(icon), null, if (onLeft) Modifier.padding(end = 12.dp) else Modifier.padding(start = 12.dp), ink)
    if (onLeft) words()
}
