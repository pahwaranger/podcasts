package io.github.pahwaranger.podcasts.wear.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.LevelIndicator
import androidx.wear.compose.material3.LevelIndicatorDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TextButton
import io.github.pahwaranger.podcasts.playback.at
import io.github.pahwaranger.podcasts.watch.Now
import io.github.pahwaranger.podcasts.wear.R
import io.github.pahwaranger.podcasts.wear.WatchModel
import kotlin.math.abs
import kotlinx.coroutines.delay

/** Where the episode is, counted along while it plays. */
@Composable
fun positionOf(now: Now): State<Long> = produceState(now.positionAt(System.currentTimeMillis()), now) {
    while (true) {
        value = now.positionAt(System.currentTimeMillis())
        if (!now.playing) break
        delay(500)
    }
}

/** From this width on, Google's own player has bigger buttons, and a third one at the bottom. */
private const val WIDE = 225

/** How far the crown turns for one step of volume. */
private const val STEP_PX = 48f

@Composable
fun PlayerScreen(model: WatchModel, go: (String) -> Unit) {
    val now by model.now.collectAsStateWithLifecycle()
    val here by model.here.collectAsStateWithLifecycle()
    val library by model.library.collectAsStateWithLifecycle()
    val current = now ?: return
    val position by positionOf(current)
    val ads = current.ads.at(position)

    // Counts the turns of the crown, so that the volume shows for a while after each.
    var turns by remember { mutableIntStateOf(0) }
    var turned by remember { mutableFloatStateOf(0f) }
    val showVolume by produceState(false, turns) {
        value = turns > 0
        delay(1_500)
        value = false
    }
    val focus = remember { FocusRequester() }
    ScreenScaffold(scrollIndicator = null, contentPadding = PaddingValues(0.dp)) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .onRotaryScrollEvent { event ->
                    turned += event.verticalScrollPixels
                    if (abs(turned) >= STEP_PX) {
                        model.setVolume(current.volume + (turned / STEP_PX).toInt())
                        turned %= STEP_PX
                    }
                    turns++
                    true
                }
                .requestFocusOnHierarchyActive().focusRequester(focus).focusable(),
        ) {
            val width = maxWidth
            val wide = width.value >= WIDE
            val ring = if (wide) 80.dp else 64.dp
            Column(
                Modifier.align(Alignment.TopCenter).padding(top = maxHeight * if (wide) 0.132f else 0.12f).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    current.episode.title, Modifier.padding(horizontal = width * 0.17f).fadedEdges().basicMarquee(iterations = 2, initialDelayMillis = 2_000),
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, textAlign = TextAlign.Center,
                )
                Text(
                    when {
                        current.failed -> stringResource(R.string.cant_play)
                        showVolume -> stringResource(R.string.volume, current.volume * 100 / current.maxVolume.coerceAtLeast(1))
                        ads != null -> stringResource(R.string.ads_left, LocalResources.current.countdown(((ads.endMs - position) / current.speed).toLong()))
                        else -> current.episode.show
                    },
                    Modifier.padding(horizontal = width * 0.1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (ads != null && !showVolume && !current.failed) AdColor else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(Modifier.align(Alignment.Center).fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
                val back = library?.skipBackSeconds ?: 10
                val forward = library?.skipForwardSeconds ?: 30
                val side = Modifier.size(if (wide) 72.dp else 64.dp, ring)
                Symbol(side, backIcon(back), stringResource(R.string.back_by, back), if (wide) 32.dp else 28.dp) { model.skip(-back) }
                PlayButton(current, position, ring, wide) { model.toggle() }
                Symbol(side, forwardIcon(forward), stringResource(R.string.forward_by, forward), if (wide) 32.dp else 28.dp) { model.skip(forward) }
            }
            Row(
                Modifier.align(Alignment.Center).offset(y = ring / 2 + (if (ads == null) 27.dp else 31.dp)), Arrangement.Center,
            ) {
                if (ads != null) {
                    Button(
                        { model.skipAds() }, Modifier.height(48.dp), contentPadding = PaddingValues(horizontal = 18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AdColor, contentColor = OnAdColor),
                    ) {
                        Icon(painterResource(R.drawable.ic_skip_next), null, Modifier.size(20.dp).align(Alignment.CenterVertically))
                        Text(stringResource(R.string.skip_ads), Modifier.padding(start = 6.dp).align(Alignment.CenterVertically))
                    }
                } else {
                    val small = Modifier.size(if (wide) 52.dp else 56.dp, 48.dp)
                    if (wide) TextButton({ go(SPEED) }, small) { Text(stringResource(R.string.speed_value, current.speed), style = MaterialTheme.typography.labelMedium) }
                    // The middle one has more room below it.
                    Symbol(small.offset(y = if (wide) 8.dp else 2.dp), R.drawable.ic_playlist_play, stringResource(R.string.queue), 26.dp) { go(QUEUE) }
                    Symbol(
                        small.offset(y = if (wide) 0.dp else 2.dp), if (here) R.drawable.ic_headphones else R.drawable.ic_more_horiz,
                        stringResource(R.string.more), 24.dp,
                    ) { go(MORE) }
                }
            }
            if (showVolume) LevelIndicator({ current.volume.toFloat() / current.maxVolume.coerceAtLeast(1) }, Modifier.align(Alignment.CenterStart).padding(start = 4.dp), colors = LevelIndicatorDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primary))
        }
    }
}

/** A long title slides past, and fades out where it goes on. */
private fun Modifier.fadedEdges() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.04f to Color.Black, 0.88f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

@Composable
private fun PlayButton(now: Now, position: Long, ring: Dp, wide: Boolean, onClick: () -> Unit) {
    val line = if (wide) 4.dp else 3.dp
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val done = MaterialTheme.colorScheme.primary
    Box(Modifier.size(ring), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = line.toPx()
            fun arc(from: Float, to: Float, color: Color) = drawArc(
                color, -90 + from * 360, (to - from) * 360, false, Offset(width / 2, width / 2), Size(size.width - width, size.height - width),
                style = Stroke(width, cap = StrokeCap.Round),
            )
            arc(0f, 1f, track)
            val length = now.durationMs?.takeIf { it > 0 } ?: return@Canvas
            if (position > 0) arc(0f, (position.toFloat() / length).coerceIn(0f, 1f), done)
            now.ads.forEach { arc((it.startMs.toFloat() / length).coerceIn(0f, 1f), (it.endMs.toFloat() / length).coerceIn(0f, 1f), AdColor) }
        }
        IconButton(
            onClick, Modifier.size(if (wide) 70.dp else 54.dp),
            colors = IconButtonDefaults.filledIconButtonColors(),
        ) {
            Icon(
                painterResource(if (now.playing) R.drawable.ic_pause_filled else R.drawable.ic_play_arrow_filled),
                stringResource(if (now.playing) R.string.pause else R.string.play), Modifier.size(if (wide) 32.dp else 26.dp),
            )
        }
    }
}

@Composable
private fun Symbol(modifier: Modifier, icon: Int, label: String, size: Dp, onClick: () -> Unit) =
    IconButton(onClick, modifier, colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
        Icon(painterResource(icon), label, Modifier.size(size))
    }

private fun backIcon(seconds: Int) = when (seconds) {
    5 -> R.drawable.ic_replay_5
    30 -> R.drawable.ic_replay_30
    else -> R.drawable.ic_replay_10
}

private fun forwardIcon(seconds: Int) = if (seconds == 10) R.drawable.ic_forward_10 else R.drawable.ic_forward_30
