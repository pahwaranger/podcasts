package io.github.pahwaranger.podcasts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.AdBreak

@Composable
fun MiniPlayer(now: NowPlaying, onOpen: () -> Unit, onToggle: () -> Unit, onSkipAds: () -> Unit, onUndoSkip: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surfaceContainerHigh).testTag("mini-player")) {
        Row(Modifier.height(57.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).fillMaxHeight()
                    .clickable(onClickLabel = stringResource(R.string.open_player), onClick = onOpen)
                    .padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Artwork(now.row.showImageUrl, 40.dp, corner = 4.dp)
                Column {
                    Text(
                        now.row.episode.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    now.ad?.let { Text(adsLeft(it, now), style = MaterialTheme.typography.bodySmall, color = adTextColor, maxLines = 1) }
                }
            }
            if (now.skipped != null) TextButton(onUndoSkip) { Text(stringResource(R.string.undo_skip)) }
            else if (now.ad != null) TextButton(onSkipAds) { Text(stringResource(R.string.skip_ads)) }
            IconAction(
                if (now.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                stringResource(if (now.playing) R.string.pause else R.string.play),
                onClick = onToggle,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.5.dp).background(colors.outlineVariant).adMarks(now, 3.dp)) {
            Box(Modifier.fillMaxWidth(now.progress).fillMaxHeight().background(colors.primary))
        }
    }
}

@Composable
fun PlayerContent(
    now: NowPlaying,
    onToggle: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipAds: () -> Unit,
    onUndoSkip: () -> Unit,
    onEpisode: () -> Unit,
    onShow: () -> Unit,
    onQueue: () -> Unit,
    controls: PlayerControls,
) {
    var panel by rememberSaveable { mutableStateOf<PlayerPanel?>(null) }
    val type = MaterialTheme.typography
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 40.dp).testTag("player"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (panel == null) Box(
            Modifier.padding(horizontal = 41.dp).widthIn(max = 329.dp).fillMaxWidth().aspectRatio(1f),
            contentAlignment = Alignment.BottomEnd,
        ) {
            AsyncImage(
                model = now.row.showImageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
                    .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            )
            AdsPill(now, onSkipAds, onUndoSkip)
        }
        Behind(panel != null, onClick = { panel = null }) {
            Text(
                now.row.episode.title,
                Modifier.padding(top = 12.dp).clickable(onClick = onEpisode).padding(start = 36.dp, end = 36.dp, top = 12.dp),
                style = type.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
            val ad = now.ad.takeUnless { now.failed }
            Text(
                if (now.failed) stringResource(R.string.cant_play) else if (ad != null) adsLeft(ad, now) else now.row.showTitle,
                Modifier.clickable(onClick = onShow).padding(start = 36.dp, end = 36.dp, top = 12.dp, bottom = 12.dp),
                style = if (ad != null) type.bodyMedium.copy(fontWeight = FontWeight.Medium) else type.bodyMedium,
                color = if (now.failed) MaterialTheme.colorScheme.error else if (ad != null) adTextColor else muted,
                textAlign = TextAlign.Center,
            )
            Scrubber(now, onSeek)
            Row(
                Modifier.padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                IconButton(onQueue) { Icon(painterResource(R.drawable.ic_playlist_play), stringResource(R.string.queue), Modifier.size(26.dp)) }
                val (back, forward) = controls.skipBack to controls.skipForward
                IconButton(onBack) { Icon(painterResource(skipBackIcon(back)), stringResource(R.string.skip_back_by, back), Modifier.size(32.dp)) }
                FilledIconButton(onToggle, Modifier.size(54.dp)) {
                    Icon(
                        painterResource(if (now.playing) R.drawable.ic_pause_filled else R.drawable.ic_play_arrow_filled),
                        stringResource(if (now.playing) R.string.pause else R.string.play),
                        Modifier.size(34.dp),
                    )
                }
                IconButton(onForward) {
                    val icon = if (forward == 10) R.drawable.ic_forward_10 else R.drawable.ic_forward_30
                    Icon(painterResource(icon), stringResource(R.string.skip_forward_by, forward), Modifier.size(32.dp))
                }
                // Keeps the play button in the middle.
                Spacer(Modifier.size(48.dp))
            }
        }
        when (panel) {
            null -> ControlsRow(controls, onOpen = { panel = it })
            PlayerPanel.SPEED -> SpeedPanel(controls, onClose = { panel = null })
            PlayerPanel.SLEEP -> SleepPanel(controls, onClose = { panel = null })
        }
    }
}

@Composable
private fun adsLeft(ads: AdBreak, now: NowPlaying) = stringResource(R.string.ads_left, clock(ads.endMs - now.positionMs))

/** Marks the ads along a line, a little thicker than the line is. */
@Composable
private fun Modifier.adMarks(now: NowPlaying, thickness: Dp): Modifier {
    val length = now.durationMs?.takeIf { it > 0 } ?: return this
    val color = adColor
    return drawWithContent {
        drawContent()
        for (ads in now.ads) {
            val from = size.width * (ads.startMs.toFloat() / length).coerceAtMost(1f)
            val to = size.width * (ads.endMs.toFloat() / length).coerceAtMost(1f)
            val height = thickness.toPx()
            drawRect(color, Offset(from, (size.height - height) / 2), Size((to - from).coerceAtLeast(2.dp.toPx()), height))
        }
    }
}

/** Lies over the artwork: the way past the ads, and then the way back. */
@Composable
private fun AdsPill(now: NowPlaying, onSkip: () -> Unit, onUndo: () -> Unit) {
    val modifier = Modifier.padding(12.dp).heightIn(min = 48.dp)
    val type = MaterialTheme.typography
    val skipped = now.skipped
    if (skipped != null) {
        Surface(modifier.fillMaxWidth(), CircleShape, shadowElevation = 4.dp) {
            Row(Modifier.padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.skipped_ads, clock(skipped.toMs - skipped.fromMs + 500)),
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = type.bodyMedium,
                )
                TextButton(onUndo) { Text(stringResource(R.string.undo)) }
            }
        }
    } else if (now.ad != null) {
        Surface(onSkip, modifier, shape = CircleShape, shadowElevation = 4.dp) {
            Row(
                Modifier.padding(start = 20.dp, end = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.skip_ads), style = type.titleMedium)
                Icon(painterResource(R.drawable.ic_skip_next), null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

private fun skipBackIcon(seconds: Int) = when (seconds) {
    5 -> R.drawable.ic_replay_5
    30 -> R.drawable.ic_replay_30
    else -> R.drawable.ic_replay_10
}

/** While a finger is down the bar follows it. Audio moves only on release. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Scrubber(now: NowPlaying, onSeek: (Long) -> Unit) {
    var dragged by remember { mutableStateOf<Float?>(null) }
    val length = now.durationMs ?: 0L
    val fraction = dragged ?: now.progress
    val position = dragged?.let { (it * length).toLong() } ?: now.positionMs
    val slider = remember { SliderState() }
    slider.value = fraction
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.position)
    Column(Modifier.padding(start = 30.dp, end = 30.dp, top = 8.dp)) {
        Slider(
            state = slider,
            onValueChange = { dragged = it },
            onValueChangeFinished = {
                dragged?.let { onSeek((it * length).toLong()) }
                dragged = null
            },
            enabled = length > 0,
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = clock(position)
            },
            // The slider makes this at least 16 dp tall and puts a shorter one at the top, off the line.
            thumb = {
                Box(Modifier.size(width = 12.dp, height = 16.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(12.dp).background(colors.primary, CircleShape))
                }
            },
            track = {
                // The part that is on the phone is darker than the rest, and what has played is darker still. All are shades of
                // one color, because a wallpaper's grays can be too close to them.
                Box(Modifier.fillMaxWidth().height(2.dp).background(lerp(colors.surface, colors.primary, 0.2f)).adMarks(now, 6.dp)) {
                    Box(Modifier.fillMaxWidth(now.onPhone).height(2.dp).background(lerp(colors.surface, colors.primary, 0.5f)))
                    Box(Modifier.fillMaxWidth(fraction).height(2.dp).background(colors.primary))
                }
            },
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val style = MaterialTheme.typography.bodySmall
            Text(clock(position), Modifier.testTag("elapsed"), style = style, color = colors.onSurfaceVariant)
            if (length > 0) Text("-" + clock(length - position), style = style, color = colors.onSurfaceVariant)
        }
    }
}
