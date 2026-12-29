package io.github.pahwaranger.podcasts.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.AdChoice
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.feed.notesHtml

@Composable
fun ShowScreen(
    page: Load<ShowPage>,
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
    onUnplayed: (Long) -> Unit,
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
                        SubscribedChips(show, subscribing, downloadAll, onSubscribe, onDownload, onQueue)
                    }
                }
                if (show.subscribed && !actions.compact) item(key = "new-episodes") {
                    NewEpisodes(show, downloadAll, onDownload, onQueue)
                }
                items(page.value.episodes, key = { it.id }) { episode ->
                    CatalogueCard(episode, actions.status(episode.id), now, onOpen = { onEpisode(episode.id) }, onUnplayed = { onUnplayed(episode.id) })
                }
                if (page.value.episodes.isEmpty()) item(key = "none") { Empty(stringResource(R.string.no_episodes), "") }
            }
        }
    }
}

@Composable
private fun AboutShow(show: Show, subscribing: Boolean, onSubscribe: () -> Unit, compact: Boolean, chips: @Composable () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = if (compact) 8.dp else 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Artwork(show.imageUrl, if (compact) 56.dp else 92.dp)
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
        val shape = RoundedCornerShape(8.dp)
        val padding = Modifier.padding(top = 8.dp)
        if (show.subscribed && compact) {
            chips()
        } else if (show.subscribed) {
            OutlinedButton(onSubscribe, padding, enabled = !subscribing, shape = shape) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.padding(end = 8.dp).size(20.dp))
                Text(stringResource(R.string.subscribed))
            }
        } else {
            Button(onSubscribe, padding, enabled = !subscribing, shape = shape) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.padding(end = 8.dp).size(20.dp))
                Text(stringResource(R.string.subscribe))
            }
        }
    }
}

/** The compact layout's way to unsubscribe, and to choose what happens by itself when the show has something new. */
@Composable
private fun SubscribedChips(
    show: Show, subscribing: Boolean, downloadAll: Boolean, onSubscribe: () -> Unit, onDownload: (Boolean) -> Unit, onQueue: (Boolean) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(R.drawable.ic_check, R.string.subscribed, R.string.subscribed, true, enabled = !subscribing) { onSubscribe() }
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

/** Three have to fit side by side, also with larger text. So the label is short, and screen readers get the whole [name]. */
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
fun EpisodeScreen(page: EpisodePage?, actions: EpisodeActions, now: Long, onBack: () -> Unit, onShow: (String) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackBar("", onBack)
        if (page == null) return@Column
        val episode = page.row.episode
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp).testTag("episode")) {
            Row(
                Modifier.fillMaxWidth().clickable { onShow(page.row.showFeedUrl) }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                Artwork(page.row.showImageUrl, 67.dp)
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
                val status = actions.status(episode.id)
                EpisodeButtons(episode, status, Modifier.padding(top = 9.dp))
                status.ads?.let { AdsFound(it, skipped = actions.adChoice == AdChoice.SKIP) }
                Notes(episode.notes)
            }
        }
    }
}

/** Says in words what the circle of the play button shows, and also that there is nothing to show. */
@Composable
private fun AdsFound(ads: List<AdBreak>, skipped: Boolean) {
    val style = MaterialTheme.typography.bodyMedium
    val modifier = Modifier.padding(top = 9.dp)
    if (ads.isEmpty()) {
        Text(stringResource(R.string.no_ads_found), modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = style)
        return
    }
    Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_skip_next), null, Modifier.size(20.dp), adColor)
        val length = savedLabel(ads.sumOf { it.endMs - it.startMs })
        val text = if (skipped) R.plurals.ads_found_skipped else R.plurals.ads_found
        Text(pluralStringResource(text, ads.size, ads.size, length), color = adTextColor, style = style)
    }
}

/** Show notes with their paragraphs, lists and links. */
@Composable
private fun Notes(notes: String) {
    val context = LocalContext.current
    val link = MaterialTheme.colorScheme.primary
    val text = remember(notes, link) {
        AnnotatedString.fromHtml(notesHtml(notes), TextLinkStyles(SpanStyle(color = link))) { clicked ->
            val uri = (clicked as? LinkAnnotation.Url)?.url?.toUri()
            // Notes are written by strangers, so they may only open web pages and mail.
            if (uri?.scheme?.lowercase() in setOf("http", "https", "mailto")) {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (_: ActivityNotFoundException) {
                    // Nothing on this phone opens such links.
                }
            }
        }
    }
    SelectionContainer { Text(text, Modifier.padding(top = 14.dp), style = MaterialTheme.typography.bodyLarge) }
}
