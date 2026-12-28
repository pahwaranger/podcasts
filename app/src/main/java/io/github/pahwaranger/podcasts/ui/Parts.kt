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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
import io.github.pahwaranger.podcasts.data.AdBreak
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
fun EmptyAction(@DrawableRes icon: Int?, label: String, main: Boolean = true, onClick: () -> Unit) {
    val modifier = Modifier.heightIn(48.dp).widthIn(264.dp)
    val shape = RoundedCornerShape(8.dp)
    val content: @Composable RowScope.() -> Unit = {
        if (icon != null) Icon(painterResource(icon), null, Modifier.padding(end = 8.dp).size(20.dp))
        Text(label, textAlign = if (icon == null) TextAlign.Center else null)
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
) {
    val episode = row.episode
    val unplay = onUnplayed.takeIf { episode.played && !status.playing }
    val done = unplay != null
    Column(Modifier.fillMaxWidth().background(if (done) completedColor else Color.Transparent)) {
        EpisodeDivider(done)
        if (status.compact) {
            EpisodeRow(episode, status, ageLabel(episode.publishedAt, now, short = true), onOpen, row, onUnplayed = unplay)
            return@Column
        }
        Column(Modifier.padding(bottom = 10.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onShow).padding(start = 16.dp, end = 16.dp, top = 17.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Artwork(row.showImageUrl, 36.dp, Modifier.completedFade(done), corner = 4.dp)
                Column {
                    Text(
                        row.showTitle, color = episodeInk(done), style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    AgeAndLength(episode, now, done)
                }
            }
            EpisodeText(episode, Modifier.clickable(onClick = onOpen).padding(start = 16.dp, end = 16.dp, top = 7.dp), episodeInk(done))
            EpisodeButtons(episode, status, unplay = unplay, modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 9.dp))
        }
    }
}

/** One episode on its own show's page, where naming the show again would be noise. A completed one looks as it does on Home. */
@Composable
fun CatalogueCard(episode: Episode, status: EpisodeStatus, now: Long, onOpen: () -> Unit, onUnplayed: () -> Unit) {
    val unplay = onUnplayed.takeIf { episode.played && !status.playing }
    val done = unplay != null
    Column(Modifier.fillMaxWidth().background(if (done) completedColor else Color.Transparent)) {
        EpisodeDivider(done)
        if (status.compact) {
            EpisodeRow(episode, status, ageLabel(episode.publishedAt, now, short = true), onOpen, onUnplayed = unplay)
            return@Column
        }
        Column(Modifier.padding(bottom = 10.dp)) {
            Column(Modifier.clickable(onClick = onOpen).padding(start = 16.dp, end = 16.dp, top = 17.dp)) {
                AgeAndLength(episode, now, done)
                EpisodeText(episode, ink = episodeInk(done))
            }
            EpisodeButtons(episode, status, unplay = unplay, modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 9.dp))
        }
    }
}

/** The play button, which usually says the length, is gone from a completed episode. */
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
        Text(episode.title, color = ink, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (episode.summary.isNotEmpty()) {
            Text(
                episode.summary,
                Modifier.padding(top = 1.dp),
                color = ink,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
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
fun PlayPill(episode: Episode, status: EpisodeStatus, modifier: Modifier = Modifier) =
    Pill(stateLabel(episode, status.playing) ?: stringResource(R.string.play), playAction(episode, status), modifier, status.onToggle) {
        PlayIcon(episode, status, 22.dp)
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
fun playAction(episode: Episode, status: EpisodeStatus): String {
    val action = stringResource(if (status.playing) R.string.pause_episode else R.string.play_episode, episode.title)
    val state = stateLabel(episode, status.playing) ?: stringResource(R.string.play)
    val ads = if (status.ads.isNullOrEmpty()) null else stringResource(R.string.has_ads)
    return listOfNotNull(action, state, ads).joinToString()
}

/** A play sign in a circle, which fills up as you listen. The circle shows where the ads are. */
@Composable
fun PlayIcon(episode: Episode, status: EpisodeStatus, size: Dp) {
    val playing = status.playing
    val tint = MaterialTheme.colorScheme.primary
    val length = episode.durationMs
    if (!playing && length != null && episode.positionMs > 0) {
        Box(Modifier.size(size).adMarks(episode, status.ads), contentAlignment = Alignment.Center) {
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
        // The replay arrow has no circle to mark.
        val marks = if (episode.played && !playing) null else status.ads
        Icon(painterResource(icon), null, Modifier.size(size).adMarks(episode, marks), tint)
    }
}

/** Marks the [ads] on the circle of a play button, a little thicker than the circle is. */
@Composable
private fun Modifier.adMarks(episode: Episode, ads: List<AdBreak>?): Modifier {
    if (ads.isNullOrEmpty()) return this
    // A feed can give the length without the ads.
    val length = maxOf(episode.durationMs ?: return this, ads.last().endMs).toFloat()
    val color = adColor
    return drawWithContent {
        drawContent()
        val circle = size.minDimension * 0.77f
        val corner = Offset((size.width - circle) / 2, (size.height - circle) / 2)
        for ((start, end) in ads) {
            val from = 360 * start / length
            val sweep = (360 * (end - start) / length).coerceAtLeast(SHORTEST_MARK)
            drawArc(
                color, from.coerceAtMost(360 - sweep) - 90, sweep, useCenter = false, topLeft = corner, size = Size(circle, circle),
                style = Stroke(size.minDimension * 0.13f),
            )
        }
    }
}

/** In degrees. Anything shorter is hard to see. */
private const val SHORTEST_MARK = 14f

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
