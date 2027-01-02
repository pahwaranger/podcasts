package io.github.pahwaranger.podcasts.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.SUMMARY_LENGTH
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.directory.FoundEpisode

@Composable
fun ShowScreen(
    page: Load<ShowPage>,
    older: Load<Nothing>?,
    onOlder: () -> Unit,
    actions: EpisodeActions,
    subscribing: Boolean,
    downloadAll: Boolean,
    now: Long,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSubscribe: () -> Unit,
    onAutoDownload: (Long, Boolean) -> Unit,
    onAutoQueue: (Long, Boolean) -> Unit,
    onEpisode: (Long) -> Unit,
    onMenu: (Long) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        BackBar("", onBack) {
            if (page is Load.Done) IconAction(R.drawable.ic_more_vert, stringResource(R.string.more_options)) { onMenu(page.value.show.id) }
        }
        when (page) {
            Load.Loading -> Loading()
            Load.Failed -> Failed(stringResource(R.string.show_failed), onRetry)
            is Load.Done -> LazyColumn(Modifier.fillMaxSize().testTag("show")) {
                val show = page.value.show
                val onDownload = { on: Boolean -> onAutoDownload(show.id, on) }
                val onQueue = { on: Boolean -> onAutoQueue(show.id, on) }
                item(key = "about") {
                    AboutShow(show, subscribing, onSubscribe, actions.compact) {
                        SubscribedChips(show, downloadAll, onDownload, onQueue)
                    }
                }
                if (show.subscribed && !actions.compact) item(key = "new-episodes") {
                    NewEpisodes(show, downloadAll, onDownload, onQueue)
                }
                items(page.value.episodes, key = { it.id }) { episode ->
                    CatalogueCard(episode, show.imageUrl, actions.status(episode.id), now, onOpen = { onEpisode(episode.id) })
                }
                if (page.value.episodes.isEmpty()) item(key = "none") { Empty(stringResource(R.string.no_episodes), "") }
                if (show.leftOut > 0) item(key = "older") { OlderEpisodes(show.leftOut, older, onOlder) }
            }
        }
    }
}

/** Stands where the list ends, because the phone doesn't store what came before. */
@Composable
private fun OlderEpisodes(count: Int, loading: Load<Nothing>?, onShow: () -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(pluralStringResource(R.plurals.older_episodes, count, count), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(if (loading == Load.Failed) R.string.older_episodes_failed else R.string.older_episodes_body),
            Modifier.padding(bottom = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
        )
        if (loading == Load.Loading) CircularProgressIndicator()
        else EmptyAction(R.drawable.ic_history, stringResource(R.string.show_older_episodes), main = false, onClick = onShow)
    }
}

@Composable
private fun AboutShow(show: Show, subscribing: Boolean, onSubscribe: () -> Unit, compact: Boolean, chips: @Composable () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = if (compact) 8.dp else 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Box {
                val size = if (compact) 56.dp else 92.dp
                Artwork(show.imageUrl, size)
                // On the small cover it hangs off the corner, to hide less of it.
                val corner = size - if (compact) 36.dp else 44.dp
                SubscribeDot(show.title, show.subscribed, subscribing, Modifier.offset(corner, corner), onSubscribe)
            }
            Column {
                Text(show.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(show.author, style = MaterialTheme.typography.bodyMedium, color = muted)
            }
        }
        if (show.description.isNotEmpty()) {
            var whole by rememberSaveable { mutableStateOf(false) }
            Text(
                show.description,
                Modifier.padding(top = if (compact) 0.dp else 6.dp).clickable { whole = !whole }.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = muted,
                maxLines = if (whole) Int.MAX_VALUE else if (compact) 1 else 3, overflow = TextOverflow.Ellipsis,
            )
        }
        if (show.subscribed && compact) chips()
    }
}

/** The compact layout's way to choose what happens by itself when the show has something new. */
@Composable
private fun SubscribedChips(
    show: Show, downloadAll: Boolean, onDownload: (Boolean) -> Unit, onQueue: (Boolean) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(R.drawable.ic_arrow_circle_down, R.string.auto, R.string.auto_download, downloadAll || show.autoDownload, enabled = !downloadAll, onDownload)
        Chip(R.drawable.ic_playlist_add, R.string.auto, R.string.auto_queue, show.autoQueue, onChange = onQueue)
    }
    if (downloadAll) {
        Text(
            stringResource(R.string.auto_download_chip_by_settings), Modifier.padding(bottom = 4.dp),
            MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** They have to fit side by side, also with larger text. So the label is short, and screen readers get the whole [name]. */
@Composable
private fun Chip(
    @DrawableRes icon: Int, label: Int, name: Int, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit,
) = FilterChip(
    on, { onChange(!on) }, enabled = enabled,
    label = {
        val full = stringResource(name)
        Text(
            stringResource(label), Modifier.clearAndSetSemantics { contentDescription = full },
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp), maxLines = 1,
        )
    },
    leadingIcon = { Icon(painterResource(icon), null, Modifier.size(18.dp)) },
    horizontalArrangement = Arrangement.spacedBy(5.dp),
    contentPadding = PaddingValues(start = 7.dp, end = 9.dp),
)

/** What happens by itself when a show you subscribe to has something new. */
@Composable
private fun NewEpisodes(show: Show, downloadAll: Boolean, onDownload: (Boolean) -> Unit, onQueue: (Boolean) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.padding(bottom = 8.dp)) {
        SwitchRow(
            stringResource(R.string.auto_download_new), downloadAll || show.autoDownload, onDownload,
            if (downloadAll) stringResource(R.string.auto_download_by_settings) else "", enabled = !downloadAll, margin = 16.dp,
        ) { Icon(painterResource(R.drawable.ic_arrow_circle_down), null, tint = muted) }
        SwitchRow(stringResource(R.string.auto_queue_new), show.autoQueue, onQueue, margin = 16.dp) {
            Icon(painterResource(R.drawable.ic_playlist_add), null, tint = muted)
        }
    }
}

@Composable
fun EpisodeScreen(
    page: EpisodePage?, actions: EpisodeActions, now: Long, onBack: () -> Unit, onRetry: () -> Unit, onShow: (String) -> Unit,
    withEpisode: (FoundEpisode, (Long) -> Unit) -> Unit, onPlayFrom: (id: Long, positionMs: Long) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        BackBar("", onBack)
        if (page == null) return@Column
        val episode = page.row.episode
        val status = if (page.found == null) actions.status(episode.id) else actions.status(null) { action -> withEpisode(page.found, action) }
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp).testTag("episode")) {
            Row(
                Modifier.fillMaxWidth().clickable { onShow(page.row.showFeedUrl) }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                Artwork(page.row.cover(ofEpisode = true), 67.dp)
                Column {
                    Text(page.row.showTitle, style = MaterialTheme.typography.titleMedium)
                    Text(page.author, style = MaterialTheme.typography.bodyMedium, color = muted)
                }
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
                ageLabel(episode.publishedAt, now)?.let {
                    Text(it, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodySmall, color = muted)
                }
                Text(
                    episode.title, Modifier.padding(top = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
                EpisodeButtons(episode, status, Modifier.padding(top = 9.dp))
                when (val notes = page.notes) {
                    is Load.Done -> if (notes.value != null) Notes(notes.value, episode.durationMs) { onPlayFrom(episode.id, it) } else {
                        StartOfNotes(episode.summary)
                        Text(stringResource(R.string.notes_gone), Modifier.padding(top = 16.dp), muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    Load.Loading -> {
                        StartOfNotes(episode.summary)
                        NotesPlaceholder()
                    }
                    Load.Failed -> {
                        StartOfNotes(episode.summary)
                        Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                stringResource(R.string.notes_failed), Modifier.padding(bottom = 12.dp), muted,
                                textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                            )
                            EmptyAction(R.drawable.ic_replay, stringResource(R.string.try_again), main = false, onClick = onRetry)
                        }
                    }
                }
            }
        }
    }
}

/** What is stored of every episode's notes. */
@Composable
private fun StartOfNotes(summary: String) = Text(
    if (summary.length < SUMMARY_LENGTH) summary else "$summary…", Modifier.padding(top = 14.dp),
    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 20.sp),
)

/** How wide each line of the placeholder is. A gap sets off the second paragraph. */
private val PLACEHOLDER = listOf(listOf(1f, 0.94f, 0.62f), listOf(1f, 0.88f, 0.97f, 0.41f))

/** Stands where the rest of the notes will be, in lines as far apart as theirs. */
@Composable
private fun NotesPlaceholder() {
    val pulse by rememberInfiniteTransition(label = "placeholder").animateFloat(
        1f, 0.45f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "placeholder",
    )
    val line = with(LocalDensity.current) { 20.sp.toDp() }
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(
        Modifier.fillMaxWidth().padding(top = 10.dp).progressSemantics().graphicsLayer { alpha = pulse },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (paragraph in PLACEHOLDER) Column {
            for (width in paragraph) Box(Modifier.fillMaxWidth(width).height(line), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.fillMaxWidth().height(line * 0.55f).background(color, CircleShape))
            }
        }
    }
}
