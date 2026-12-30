package io.github.pahwaranger.podcasts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.playback.Casting
import io.github.pahwaranger.podcasts.playback.Speaker

@Composable
fun MiniPlayer(now: NowPlaying, speaker: Speaker?, onOpen: () -> Unit, onToggle: () -> Unit) {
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
                    if (speaker != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        val label = speakerLabel(speaker)
                        if (speaker.connected) Icon(painterResource(R.drawable.ic_cast_connected), null, Modifier.size(14.dp), colors.primary)
                        Text(
                            if (speaker.connected) speaker.name else label, Modifier.semantics { contentDescription = label },
                            style = MaterialTheme.typography.bodySmall, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            IconAction(
                if (now.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                stringResource(if (now.playing) R.string.pause else R.string.play),
                onClick = onToggle,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.5.dp).background(colors.outlineVariant)) {
            Box(Modifier.fillMaxWidth(now.progress).fillMaxHeight().background(colors.primary))
        }
    }
}

/** Where it plays, or tries to. */
@Composable
private fun speakerLabel(speaker: Speaker) =
    stringResource(if (speaker.connected) R.string.casting_to else R.string.connecting_to, speaker.name)

/** Blue while you cast, and pale until the speaker answers. */
@Composable
fun CastButton(casting: Casting, speaker: Speaker?) {
    val color = if (speaker == null) LocalContentColor.current else MaterialTheme.colorScheme.primary
    CompositionLocalProvider(LocalContentColor provides color) {
        casting.Button(Modifier.alpha(if (speaker?.connected == false) 0.5f else 1f))
    }
}

@Composable
fun PlayerContent(
    now: NowPlaying,
    speaker: Speaker?,
    castButton: @Composable () -> Unit,
    onPlayHere: () -> Unit,
    onToggle: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onSeek: (Long) -> Unit,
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
        if (panel == null) AsyncImage(
            model = now.row.showImageUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.padding(horizontal = 41.dp).widthIn(max = 329.dp).fillMaxWidth().aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
        Behind(panel != null, onClick = { panel = null }) {
            Text(
                now.row.episode.title,
                Modifier.padding(top = 12.dp).clickable(onClick = onEpisode).padding(start = 36.dp, end = 36.dp, top = 12.dp),
                style = type.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
            Text(
                when {
                    speaker?.failed == true -> stringResource(R.string.speaker_cant_play, speaker.name)
                    now.failed -> stringResource(R.string.cant_play)
                    else -> now.row.showTitle
                },
                Modifier.clickable(onClick = onShow).padding(start = 36.dp, end = 36.dp, top = 12.dp, bottom = 12.dp),
                style = type.bodyMedium, color = if (now.failed || speaker?.failed == true) MaterialTheme.colorScheme.error else muted,
                textAlign = TextAlign.Center,
            )
            if (speaker?.failed == true) OutlinedButton(onPlayHere, shape = RoundedCornerShape(8.dp)) { Text(stringResource(R.string.play_on_phone)) }
            else if (speaker != null) Text(
                speakerLabel(speaker), Modifier.padding(start = 36.dp, end = 36.dp, bottom = 4.dp), style = type.titleSmall,
                color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center,
            )
            Scrubber(if (speaker?.connected == true) now.copy(onPhone = 0f) else now, onSeek)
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
                // Takes its space even when this phone can't cast, which keeps the play button in the middle.
                Box(Modifier.size(48.dp)) { castButton() }
            }
        }
        when (panel) {
            null -> ControlsRow(controls, onOpen = { panel = it })
            PlayerPanel.SPEED -> SpeedPanel(controls, onClose = { panel = null })
            PlayerPanel.SLEEP -> SleepPanel(controls, onClose = { panel = null })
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
                Box(Modifier.fillMaxWidth().height(2.dp).background(lerp(colors.surface, colors.primary, 0.2f))) {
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
