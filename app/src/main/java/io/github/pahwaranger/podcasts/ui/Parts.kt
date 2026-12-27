package io.github.pahwaranger.podcasts.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import java.time.ZoneId

@Composable
fun Artwork(url: String?, size: Dp, modifier: Modifier = Modifier, corner: Dp = 8.dp) {
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    )
}

@Composable
fun IconAction(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier) { Icon(painterResource(icon), label) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainBar() = CenterAlignedTopAppBar(
    title = {
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) = TopAppBar(
    title = { Text(title, style = MaterialTheme.typography.titleLarge) },
    navigationIcon = { IconAction(R.drawable.ic_arrow_back, stringResource(R.string.back), onClick = onBack) },
    actions = { actions() },
)

@Composable
fun Empty(title: String, body: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 104.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (action != null) {
            Spacer(Modifier.height(24.dp))
            Button(onClick = onAction, shape = RoundedCornerShape(8.dp), modifier = Modifier.height(48.dp).widthIn(264.dp)) {
                Icon(painterResource(R.drawable.ic_add_link), null, Modifier.padding(end = 8.dp).size(20.dp))
                Text(action)
            }
        }
    }
}

/** One episode in a feed: who and when, the title, two lines of notes, and the play button. */
@Composable
fun EpisodeCard(row: EpisodeWithShow, playing: Boolean, now: Long, onToggle: () -> Unit) {
    val episode = row.episode
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 17.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Artwork(row.showImageUrl, 36.dp, corner = 4.dp)
                Column {
                    Text(row.showTitle, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ageLabel(episode.publishedAt, now)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(
                episode.title,
                Modifier.padding(top = 14.dp),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (episode.summary.isNotEmpty()) {
                Text(
                    episode.summary,
                    Modifier.padding(top = 1.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PlayPill(episode, playing, Modifier.padding(top = 9.dp), onToggle)
        }
    }
}

/** The outline is 32 dp tall as in the design, inside a 48 dp touch area. */
@Composable
private fun PlayPill(episode: Episode, playing: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val action = stringResource(if (playing) R.string.pause_episode else R.string.play_episode, episode.title)
    val length = episode.durationMs
    val label = when {
        playing -> stringResource(R.string.playing)
        length == null -> stringResource(R.string.play)
        episode.positionMs > 0 -> stringResource(R.string.time_left, lengthLabel(length - episode.positionMs))
        else -> lengthLabel(length)
    }
    Box(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { contentDescription = "$action, $label" },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .height(32.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                .padding(start = 7.dp, end = 11.dp)
                .clearAndSetSemantics {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            val tint = MaterialTheme.colorScheme.primary
            if (!playing && length != null && episode.positionMs > 0) {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { (episode.positionMs.toFloat() / length).coerceIn(0f, 1f) },
                        modifier = Modifier.size(19.dp),
                        strokeWidth = 2.dp,
                        gapSize = 0.dp,
                    )
                    Icon(painterResource(R.drawable.ic_play_arrow_filled), null, Modifier.size(13.dp), tint)
                }
            } else {
                val icon = if (playing) R.drawable.ic_pause_circle else R.drawable.ic_play_circle
                Icon(painterResource(icon), null, Modifier.size(22.dp), tint)
            }
            Text(label, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
fun lengthLabel(ms: Long): String {
    val total = minutesOf(ms)
    return when {
        total < 60 -> stringResource(R.string.minutes, total)
        total % 60 == 0 -> stringResource(R.string.hours, total / 60)
        else -> stringResource(R.string.hours_minutes, total / 60, total % 60)
    }
}

@Composable
private fun ageLabel(publishedAt: Long, now: Long): String? {
    val locale = LocalConfiguration.current.locales[0]
    return when (val age = ageOf(publishedAt, now, ZoneId.systemDefault(), locale)) {
        null -> null
        Age.Now -> stringResource(R.string.just_now)
        is Age.Minutes -> pluralStringResource(R.plurals.minutes_ago, age.count, age.count)
        is Age.Hours -> pluralStringResource(R.plurals.hours_ago, age.count, age.count)
        is Age.Days -> pluralStringResource(R.plurals.days_ago, age.count, age.count)
        is Age.On -> age.date
    }
}
