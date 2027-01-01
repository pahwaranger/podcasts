package io.github.pahwaranger.podcasts.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.pahwaranger.podcasts.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How far to swipe before letting go does something. The phone ticks when you get there. */
private val FAR_ENOUGH = 96.dp

/** A quick flick counts sooner. The speed is for a second. */
private val FLICK = 24.dp
private val FLICK_SPEED = 600.dp

private val ICON = 28.dp
private const val SPREAD_MS = 300
private const val BOUNCE_MS = 260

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
    val nowQueued by rememberUpdatedState(queued)
    val queue by rememberUpdatedState(onQueue)
    val remove by rememberUpdatedState(onRemove)

    fun reached(distance: Float) = when {
        abs(distance) < with(density) { FAR_ENOUGH.toPx() } -> null
        distance > 0 -> Swipe.QUEUE
        else -> Swipe.REMOVE
    }

    val side by remember { derivedStateOf { sign(offset) } }
    val armed by remember { derivedStateOf { reached(offset) } }
    val spread = animateFloatAsState(if (armed != null) 1f else 0f, tween(SPREAD_MS, easing = LinearEasing), label = "spread")
    var bounce by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(armed) {
        bounce = 0f
        if (armed != null) animate(0f, 1f, animationSpec = tween(BOUNCE_MS, easing = LinearEasing)) { to, _ -> bounce = to }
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
                val before = reached(offset)
                offset = (offset + by).coerceIn(-width.toFloat(), width.toFloat())
                val now = reached(offset)
                if (now != null && now != before) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            },
            Orientation.Horizontal,
            onDragStarted = {
                sliding?.cancel()
                if (offset == 0f) wasQueued = nowQueued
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
        if (side != 0f) Behind(if (side < 0) Drawn.REMOVE else if (wasQueued) Drawn.UNQUEUE else Drawn.QUEUE, { offset }, { spread.value }, { bounce }, Modifier.matchParentSize())
        Box(Modifier.absoluteOffset { IntOffset(offset.roundToInt(), 0) }.background(MaterialTheme.colorScheme.surface)) { content() }
    }
}

/** A straight stroke of an icon, around its middle. In the icon's own units, of which it is 960 wide. */
private class Stroke(val x: Float, val y: Float, val length: Float, val angle: Float = 0f)

/** How far a part of the drawing is that runs from [start] to [end] of the whole. */
internal fun part(drawn: Float, start: Float, end: Float) = FastOutSlowInEasing.transform(((drawn - start) / (end - start)).coerceIn(0f, 1f))

/** The lines of a queue, one after the other from the left. */
private fun lines(drawn: Float) = listOf(280f to part(drawn, .05f, .4f), 440f to part(drawn, .15f, .5f)).map { (y, on) -> Stroke(130 + 220 * on, y, 440 * on) } +
    part(drawn, .25f, .55f).let { Stroke(130 + 140 * it, 600f, 280 * it) }

/** What a swipe does, with its icon as strokes. They grow into the whole icon as it goes from 0 to 1. */
private enum class Drawn(@StringRes val label: Int, val strokes: (Float) -> List<Stroke>) {
    /** A short line splits in two, and one half turns to make the plus. */
    QUEUE(R.string.menu_queue, { drawn ->
        val length = 380 * part(drawn, .4f, .65f)
        lines(drawn) + Stroke(680f, 600f, length) + Stroke(680f, 600f, length, 90 * part(drawn, .6f, 1f))
    }),
    UNQUEUE(R.string.menu_unqueue, { drawn -> lines(drawn) + cross(682f, 720f, 354 * part(drawn, .4f, .65f), part(drawn, .6f, 1f)) }),
    REMOVE(R.string.swipe_remove, { drawn -> cross(480f, 480f, 712 * part(drawn, .05f, .45f), part(drawn, .4f, 1f)) }),
}

/** A line that splits in two, whose halves turn until they make an X. */
private fun cross(x: Float, y: Float, length: Float, turned: Float) = listOf(Stroke(x, y, length, 45 * turned), Stroke(x, y, length, -45 * turned))

/**
 * Says what the swipe does, on the side that the row leaves free. The icon draws itself while it moves with the row. Once
 * letting go would do it, color spreads out from the icon, which bounces. Everything runs backwards on the way back.
 * What changes in every frame is read while drawing, so that a swipe composes nothing.
 */
@Composable
private fun Behind(what: Drawn, offset: () -> Float, spread: () -> Float, bounce: () -> Float, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val color = if (what == Drawn.QUEUE) doneColor else colors.onSurfaceVariant
    val label = rememberTextMeasurer().measure(stringResource(what.label), MaterialTheme.typography.labelLarge, maxLines = 1)
    Canvas(modifier) {
        val gap = abs(offset())
        val right = offset() > 0
        val farEnough = FAR_ENOUGH.toPx()
        // In the middle of the gap at first, and later as far from the row as it was when letting go began to count.
        val fromEdge = if (gap < farEnough) gap / 2 else gap - farEnough / 2
        val middle = Offset(if (right) fromEdge else size.width - fromEdge, center.y)
        drawRect(colors.surfaceContainerHighest)
        drawCircle(color, hypot(size.width, size.height) * spread() * spread(), middle)

        val ink = lerp(colors.onSurface, colors.surface, (spread() * 4).coerceAtMost(1f))
        val unit = ICON.toPx() / 960
        val drawn = ((gap - ICON.toPx() / 2) / (farEnough - ICON.toPx() / 2)).coerceIn(0f, 1f)
        scale(1 + .2f * sin(PI.toFloat() * bounce()), middle) {
            what.strokes(drawn).filter { it.length > 0 }.forEach {
                val at = middle + Offset(it.x - 480, it.y - 480) * unit
                val half = Offset(it.length / 2 * unit, 0f)
                rotate(it.angle, at) { drawLine(ink, at - half, at + half, 60 * unit) }
            }
        }

        // The words appear once there is room for them on the far side of the icon.
        val space = ICON.toPx() / 2 + 10.dp.toPx()
        val room = gap - farEnough / 2 - space - label.size.width - 16.dp.toPx()
        val x = if (right) middle.x - space - label.size.width else middle.x + space
        drawText(label, ink, Offset(x, center.y - label.size.height / 2), alpha = spread() * (room / 24.dp.toPx()).coerceIn(0f, 1f))
    }
}
