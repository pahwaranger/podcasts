package io.github.pahwaranger.podcasts.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.Refreshed
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** One round of the animation while refreshing. It starts with the stem and the point, and is the whole icon at [WHOLE_MS]. */
private const val ROUND_MS = 1700f
private const val WHOLE_MS = 1100f

private const val SHRINK_MS = 200

/** From the end of a page's refresh to when the circle is gone. */
private const val PLAIN_MS = 600
private const val WORDS_MS = 2760
private const val FAILED_MS = 1350
private const val BOUNCE_MS = 260

/** The launcher icon's colors, which are the same in the dark. */
private val STEM = Color(0xFFA435C4)
private val POINT = Color(0xFFF7B52C)
private val INNER = Color(0xFFE4513B)
private val OUTER = Color(0xFF2B6BE0)

/** For the words next to it, and for when a refresh fails. */
private val INK = Color(0xFF1B1C1E)
private val GRAY = Color(0xFF8A9298)

/** How wide the circle is, where the words begin in it, and the room after them. */
private val CIRCLE = 40.dp
private val WORDS_START = 45.dp
private val WORDS_END = 15.dp

/**
 * A list that refreshes when you pull it down, which draws the app's icon. Then it tells how that went, if [refreshed] is
 * there by the time that [refreshing] ends.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefreshBox(
    refreshing: Boolean,
    refreshed: Refreshed?,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        refreshing, onRefresh, modifier, state,
        indicator = { AppIconIndicator(state, refreshing, refreshed, Modifier.align(Alignment.TopCenter)) },
        content = content,
    )
}

/** How much of a ring there is, from its top at 0 to its two ends at 1. */
private class Ring(val from: Float, val to: Float)

/** The launcher icon, partly drawn. */
private class Icon(val stem: Float, val point: Float, val inner: Ring, val outer: Ring)

/** What pulling has drawn. At 1, letting go refreshes. The circle is half in sight when it begins. */
private fun pulled(distance: Float): Icon {
    val drawn = (distance - .25f) / .75f
    return Icon(part(drawn, 0f, .35f), part(drawn, .2f, .5f), Ring(0f, part(drawn, .35f, .75f)), Ring(0f, part(drawn, .55f, 1f)))
}

/** Each ring opens from its top, the inner one first, and they leave in the same way. */
private fun during(ms: Float) = Icon(
    stem = 1f,
    point = 1 + .16f * sin(PI.toFloat() * (ms / 320).coerceAtMost(1f)),
    inner = Ring(part(ms, 1150f, 1450f), part(ms, 150f, 550f)),
    outer = Ring(part(ms, 1300f, 1620f), part(ms, 420f, 870f)),
)

/** From wherever the round was to the whole icon. */
private fun Icon.completed(by: Float): Icon {
    fun Ring.completed() = if (from > .98f) Ring(0f, by) else Ring(from * (1 - by), lerp(to, 1f, by))
    return Icon(1f, lerp(point, 1f, by), inner.completed(), outer.completed())
}

/** The rings draw back to where they started, which leaves the stem and the point. */
private fun Icon.withdrawn(by: Float) =
    Icon(1f, lerp(point, 1f, by), Ring(inner.from, lerp(inner.to, inner.from, by)), Ring(outer.from, lerp(outer.to, outer.from, by)))

/** What changes in every frame is read while drawing, so that the animation composes nothing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppIconIndicator(state: PullToRefreshState, refreshing: Boolean, refreshed: Refreshed?, modifier: Modifier) {
    var round by remember { mutableFloatStateOf(WHOLE_MS) }
    var end by remember { mutableFloatStateOf(0f) }
    // Until the circle has shrunk, which is after the refresh.
    var busy by remember { mutableStateOf(false) }
    // Where the circle was when the refresh ended, because Material takes it away at once.
    var stayed by remember { mutableFloatStateOf(1f) }
    val failed = refreshed != null && refreshed.failed > 0
    val says = if (refreshed == null || failed) null
    else if (refreshed.new > 0) pluralStringResource(R.plurals.came_in, refreshed.new, refreshed.new)
    else stringResource(R.string.up_to_date)
    val lasts = if (failed) FAILED_MS else if (says != null) WORDS_MS else PLAIN_MS
    LaunchedEffect(refreshing) {
        // With animations turned off, the whole icon stands still, and then so does how it went.
        val slower = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (refreshing) {
            busy = true
            round = WHOLE_MS
            end = 0f
            stayed = 1f
            if (slower == 0f) return@LaunchedEffect
            var start = -1L
            while (true) withInfiniteAnimationFrameMillis {
                if (start < 0) start = it
                round = (WHOLE_MS + (it - start) / slower) % ROUND_MS
                stayed = state.distanceFraction
            }
        } else if (busy) {
            try {
                coroutineScope {
                    val telling = launch {
                        if (slower == 0f) {
                            end = lasts - SHRINK_MS - 300f
                            delay(lasts.toLong())
                        } else animate(0f, lasts.toFloat(), animationSpec = tween(lasts, easing = LinearEasing)) { to, _ -> end = to }
                    }
                    // Pulling again is more urgent.
                    val pulling = launch {
                        snapshotFlow { state.distanceFraction }.dropWhile { it > 0f }.first { it > 0f }
                        telling.cancel()
                    }
                    telling.join()
                    pulling.cancel()
                }
            } finally { busy = false }
        }
    }

    val farEnough by remember(state) { derivedStateOf { state.distanceFraction > 1f } }
    var bounce by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(farEnough) {
        bounce = 0f
        if (farEnough && !refreshing) animate(0f, 1f, animationSpec = tween(BOUNCE_MS, easing = LinearEasing)) { to, _ -> bounce = to }
    }

    val ending = busy && !refreshing
    val shown = remember(state, ending) {
        if (!ending) state else object : PullToRefreshState by state { override val distanceFraction get() = stayed }
    }
    val words = says?.takeIf { ending }?.let { rememberTextMeasurer().measure(it, MaterialTheme.typography.labelLarge, maxLines = 1) }
    // The circle widens to make room for the words, once the icon is whole.
    fun widened() = if (words == null) 0f else part(end, 380f, 740f) * (1 - part(end, 2210f, 2510f))
    PullToRefreshDefaults.IndicatorBox(
        shown, refreshing || ending,
        modifier.graphicsLayer {
            val size = if (ending) 1 - part(end, (lasts - SHRINK_MS).toFloat(), lasts.toFloat()) else 1f
            scaleX = size
            scaleY = size
            // The middle of the circle, which is as far down as it has come.
            transformOrigin = TransformOrigin(.5f, stayed * PullToRefreshDefaults.IndicatorMaxDistance.toPx() / this.size.height - .5f)
            // It shakes its head.
            val shaking = (end - 400) / 400
            translationX = if (ending && failed && shaking in 0f..1f) 3.dp.toPx() * sin(4 * PI.toFloat() * shaking) * (1 - shaking) else 0f
        }.layout { measurable, _ ->
            val height = CIRCLE.roundToPx()
            val room = if (words == null) 0f else WORDS_START.toPx() + words.size.width + WORDS_END.toPx() - height
            val placeable = measurable.measure(Constraints.fixed(height + (room * widened()).roundToInt(), height))
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        },
        containerColor = Color.White,
    ) {
        val meaning = when {
            refreshing -> Modifier.progressSemantics()
            ending && says != null -> Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = says }
            else -> Modifier
        }
        Canvas(Modifier.fillMaxSize().then(meaning)) {
            val icon = when {
                ending && failed -> during(round).withdrawn(part(end, 0f, 350f))
                ending -> during(round).completed(part(end, 0f, 260f))
                refreshing -> during(round)
                else -> pulled(state.distanceFraction)
            }
            val gray = if (ending && failed) part(end, 150f, 450f) else 0f
            val middle = Offset(size.height / 2, size.height / 2)
            scale(1 + .2f * sin(PI.toFloat() * bounce), middle) { draw(icon, middle, gray) }
            if (words != null) drawText(
                words, INK, Offset(WORDS_START.toPx(), (size.height - words.size.height) / 2), alpha = (widened() * 4 - 3).coerceIn(0f, 1f),
            )
        }
    }
}

/** The shapes of `launcher_foreground`, of which a launcher shows the middle 72 units. */
private fun DrawScope.draw(icon: Icon, center: Offset, gray: Float) {
    val unit = size.height / 72
    val width = 5.5f * unit

    fun ring(color: Color, radius: Float, ring: Ring) {
        val length = ring.to - ring.from
        if (length < .004f) return
        val corner = center - Offset(radius, radius) * unit
        val stroke = Stroke(width * (length * 8).coerceAtMost(1f), cap = StrokeCap.Round)
        for (side in listOf(-1, 1)) {
            drawArc(lerp(color, GRAY, gray), -90 + side * 135 * ring.from, side * 135 * length, false, corner, Size(radius, radius) * (2 * unit), style = stroke)
        }
    }

    if (icon.stem > .01f) {
        val foot = center + Offset(0f, 23 * unit)
        drawLine(lerp(STEM, GRAY, gray), foot, foot - Offset(0f, 12 * unit * icon.stem), width * (icon.stem * 4).coerceAtMost(1f), StrokeCap.Round)
    }
    drawCircle(lerp(POINT, GRAY, gray), 5.75f * unit * icon.point, center)
    ring(INNER, 13f, icon.inner)
    ring(OUTER, 23f, icon.outer)
}
