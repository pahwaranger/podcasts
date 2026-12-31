package io.github.pahwaranger.podcasts.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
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

/**
 * The small round button on a cover, to subscribe to the show or unsubscribe. It looks 34 dp wide with its ring, which
 * sets it off from any cover, inside a 48 dp touch area.
 */
@Composable
fun SubscribeDot(title: String, on: Boolean, busy: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val label = stringResource(if (on) R.string.unsubscribe_from else R.string.subscribe_to, title)
    val ink = if (on) onDoneColor else MaterialTheme.colorScheme.onPrimary
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(34.dp).background(MaterialTheme.colorScheme.surface, CircleShape).padding(2.dp)
                .background(if (on) doneColor else MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), color = ink, strokeWidth = 2.dp)
            } else {
                Icon(painterResource(if (on) R.drawable.ic_check_bold else R.drawable.ic_add_bold), null, Modifier.size(24.dp), ink)
            }
        }
    }
}

@Composable
fun IconAction(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier) { Icon(painterResource(icon), label) }
}

/** The [version], if any, goes in small print after the title. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainBar(
    title: String = stringResource(R.string.app_name),
    version: String? = null,
    actions: @Composable () -> Unit = {},
) = CenterAlignedTopAppBar(
    title = {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                title,
                Modifier.alignByBaseline(),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (version != null) {
                val spoken = stringResource(R.string.version_spoken, version)
                Text(
                    stringResource(R.string.version, version),
                    Modifier.alignByBaseline().semantics { contentDescription = spoken },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    },
    actions = { actions() },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) = TopAppBar(
    title = { Text(title, style = MaterialTheme.typography.titleLarge) },
    navigationIcon = { IconAction(R.drawable.ic_arrow_back, stringResource(R.string.back), onClick = onBack) },
    actions = { actions() },
)

/** The small blue title above a part of a page. */
@Composable
fun Section(title: Int, modifier: Modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp)) = Text(
    stringResource(title), modifier.semantics { heading() },
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
)

@Composable
fun Empty(title: String, body: String, actions: @Composable () -> Unit = {}) {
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
        Spacer(Modifier.height(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { actions() }
    }
}

/** A wide button for empty screens. The main one is filled and any other is outlined. */
@Composable
fun EmptyAction(@DrawableRes icon: Int, label: String, main: Boolean = true, onClick: () -> Unit) {
    val modifier = Modifier.heightIn(48.dp).widthIn(264.dp)
    val shape = RoundedCornerShape(8.dp)
    val content: @Composable RowScope.() -> Unit = {
        Icon(painterResource(icon), null, Modifier.padding(end = 8.dp).size(20.dp))
        Text(label)
    }
    if (main) Button(onClick, modifier, shape = shape, content = content)
    else OutlinedButton(onClick, modifier, shape = shape, content = content)
}

@Composable
fun Loading() = Box(Modifier.fillMaxWidth().padding(vertical = 104.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator()
}

/** Something couldn't be loaded, and trying again may help. */
@Composable
fun Failed(title: String, onRetry: () -> Unit) = Empty(title, stringResource(R.string.check_connection)) {
    EmptyAction(R.drawable.ic_replay, stringResource(R.string.try_again), onClick = onRetry)
}

/**
 * One episode in a feed: who and when, the title, two lines of notes, and the play button.
 * With [onUnplayed], a completed episode looks finished, and that is all its button does.
 */
@Composable
fun EpisodeCard(
    row: EpisodeWithShow, status: EpisodeStatus, now: Long, onShow: () -> Unit, onOpen: () -> Unit, onUnplayed: (() -> Unit)? = null,
    opener: Modifier = Modifier,
) {
    val unplay = onUnplayed.takeIf { row.episode.played && !status.playing }
    val done = unplay != null
    Column(Modifier.fillMaxWidth().background(if (done) completedColor else Color.Transparent)) {
        EpisodeDivider(done)
        EpisodeLayout(row, status, now, onShow, onOpen, unplay, opener = opener)
    }
}

/**
 * What an episode looks like on Home and in the queue. The queue adds a [handle] on the left. What is [nowPlaying] there
 * has a sign that it plays in that place, and no queue button, because it plays already.
 * History says when it was played, as its [label], instead of when it came out, and keeps the buttons of what is [done].
 * [opener] is for the part that opens the episode.
 */
@Composable
fun EpisodeLayout(
    row: EpisodeWithShow, status: EpisodeStatus, now: Long, onShow: () -> Unit, onOpen: () -> Unit, unplay: (() -> Unit)? = null,
    label: String? = null, done: Boolean = unplay != null, nowPlaying: Boolean = false, handle: (@Composable () -> Unit)? = null,
    opener: Modifier = Modifier,
) {
    val episode = row.episode
    if (status.compact) {
        val age = label ?: ageLabel(episode.publishedAt, now, short = true)
        EpisodeRow(episode, status, age, onOpen, row.cover(status.episodeCovers), row.showTitle, handle, unplay, done, opener = opener)
    } else Row(verticalAlignment = Alignment.CenterVertically) {
        handle?.invoke()
        val start = if (handle == null) 16.dp else 0.dp
        Column(Modifier.weight(1f).padding(bottom = 10.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onShow).padding(start = start, end = 16.dp, top = 17.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Artwork(row.cover(status.episodeCovers), 36.dp, Modifier.completedFade(done), corner = 4.dp)
                Column {
                    Text(
                        row.showTitle, color = episodeInk(done), style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (label == null) AgeAndLength(episode, now, done = unplay != null)
                    else Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            EpisodeText(episode, opener.clickable(onClick = onOpen).padding(start = start, end = 16.dp, top = 7.dp), episodeInk(done))
            EpisodeButtons(episode, status, Modifier.padding(start = start, end = 8.dp, top = 9.dp), unplay, canQueue = !nowPlaying)
        }
    }
}

/**
 * One episode on its own show's page, where naming the show again would be noise. It has its own cover, or else the show's.
 * A completed one looks finished and keeps its buttons, as in History.
 */
@Composable
fun CatalogueCard(episode: Episode, showCover: String?, status: EpisodeStatus, now: Long, onOpen: () -> Unit) {
    val done = episode.played && !status.playing
    val cover = episode.imageUrl ?: showCover
    Column(Modifier.fillMaxWidth().background(if (done) completedColor else Color.Transparent)) {
        EpisodeDivider(done)
        if (status.compact) {
            EpisodeRow(episode, status, ageLabel(episode.publishedAt, now, short = true), onOpen, cover, done = done)
            return@Column
        }
        Column(Modifier.padding(bottom = 10.dp)) {
            Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 16.dp, top = 17.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Artwork(cover, 56.dp, Modifier.completedFade(done), corner = 4.dp)
                    Column {
                        AgeAndLength(episode, now, done = false)
                        EpisodeTitle(episode, episodeInk(done))
                    }
                }
                EpisodeNotes(episode, Modifier.padding(top = 7.dp), episodeInk(done))
            }
            EpisodeButtons(episode, status, Modifier.padding(start = 16.dp, end = 8.dp, top = 9.dp))
        }
    }
}

/** The play button usually says the length. It is gone from an episode that is [done]. */
@Composable
private fun AgeAndLength(episode: Episode, now: Long, done: Boolean) {
    val details = listOfNotNull(ageLabel(episode.publishedAt, now), episode.durationMs?.takeIf { done }?.let { lengthLabel(it) })
    if (details.isNotEmpty()) {
        Text(details.joinToString(DOT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EpisodeText(episode: Episode, modifier: Modifier = Modifier, ink: Color = Color.Unspecified) {
    Column(modifier.fillMaxWidth()) {
        EpisodeTitle(episode, ink)
        EpisodeNotes(episode, Modifier.padding(top = 1.dp), ink)
    }
}

@Composable
private fun EpisodeTitle(episode: Episode, ink: Color) =
    Text(episode.title, color = ink, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)

@Composable
private fun EpisodeNotes(episode: Episode, modifier: Modifier, ink: Color) {
    if (episode.summary.isEmpty()) return
    Text(episode.summary, modifier, ink, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** The words of an episode step back once it is completed. */
@Composable
fun episodeInk(done: Boolean) = if (done) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified

/** The line between two episodes. The usual one would vanish between two completed episodes. */
@Composable
fun EpisodeDivider(done: Boolean) =
    HorizontalDivider(color = MaterialTheme.colorScheme.run { if (done) outline.copy(alpha = 0.3f) else outlineVariant })

fun Modifier.completedFade(done: Boolean) = if (done) alpha(0.55f) else this

@Composable
fun PlayPill(episode: Episode, playing: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) =
    Pill(stateLabel(episode, playing) ?: stringResource(R.string.play), playAction(episode, playing), modifier, onToggle) {
        PlayIcon(episode, playing, 22.dp)
    }

/** Marks a completed episode as unplayed. */
@Composable
fun DonePill(episode: Episode, onUnplayed: () -> Unit, modifier: Modifier = Modifier) =
    Pill(stringResource(R.string.done), stringResource(R.string.done_action, episode.title), modifier, onClick = onUnplayed) {
        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
    }

/** The outline is 32 dp tall as in the design, inside a 48 dp touch area. [action] is for screen readers. */
@Composable
private fun Pill(label: String, action: String, modifier: Modifier = Modifier, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = action },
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
            icon()
            Text(label, style = MaterialTheme.typography.titleSmall)
        }
    }
}

/** Whether it is playing or played, or else how much there is to hear. Null when the feed gave no length. */
@Composable
fun stateLabel(episode: Episode, playing: Boolean): String? {
    val length = episode.durationMs
    return when {
        playing -> stringResource(R.string.playing)
        episode.played -> stringResource(R.string.played)
        length == null -> null
        episode.positionMs > 0 -> stringResource(R.string.time_left, lengthLabel(length - episode.positionMs))
        else -> lengthLabel(length)
    }
}

/** What a play button says to a screen reader. */
@Composable
fun playAction(episode: Episode, playing: Boolean): String {
    val action = stringResource(if (playing) R.string.pause_episode else R.string.play_episode, episode.title)
    return "$action, ${stateLabel(episode, playing) ?: stringResource(R.string.play)}"
}

/** A play sign in a circle, which fills up as you listen. */
@Composable
fun PlayIcon(episode: Episode, playing: Boolean, size: Dp) {
    val tint = MaterialTheme.colorScheme.primary
    val length = episode.durationMs
    if (!playing && length != null && episode.positionMs > 0) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { (episode.positionMs.toFloat() / length).coerceIn(0f, 1f) },
                modifier = Modifier.size(size * 19 / 22),
                // See-through, to show on any background.
                trackColor = tint.copy(alpha = 0.22f),
                strokeWidth = size / 11,
                gapSize = 0.dp,
            )
            Icon(painterResource(R.drawable.ic_play_arrow_filled), null, Modifier.size(size * 13 / 22), tint)
        }
    } else {
        val icon = when {
            playing -> R.drawable.ic_pause_circle
            episode.played -> R.drawable.ic_replay
            else -> R.drawable.ic_play_circle
        }
        Icon(painterResource(icon), null, Modifier.size(size), tint)
    }
}

@Composable
fun lengthLabel(ms: Long): String = LocalResources.current.lengthText(ms)

/** Like [lengthLabel], but in seconds when there is less than a minute. */
@Composable
fun savedLabel(ms: Long): String = if (ms < 60_000) stringResource(R.string.seconds_short, (ms / 1_000).toInt()) else lengthLabel(ms)

/** The calendar day of something in the past. */
@Composable
fun dayLabel(at: Long, now: Long): String = when (val day = dayOf(at, now, ZoneId.systemDefault(), LocalConfiguration.current.locales[0])) {
    Day.Today -> stringResource(R.string.today)
    Day.Yesterday -> stringResource(R.string.yesterday)
    is Day.On -> day.date
}

/** [short] is for a line that has to fit more than the age. */
@Composable
fun ageLabel(publishedAt: Long, now: Long, short: Boolean = false): String? =
    LocalResources.current.ageText(publishedAt, now, short)
