package io.github.pahwaranger.podcasts.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.feed.notesHtml

@Composable
fun ShowScreen(
    page: Load<ShowPage>,
    actions: EpisodeActions,
    subscribing: Boolean,
    now: Long,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSubscribe: () -> Unit,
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
                item(key = "about") { AboutShow(page.value.show, subscribing, onSubscribe) }
                items(page.value.episodes, key = { it.id }) { episode ->
                    CatalogueCard(episode, actions.status(episode.id), now, onOpen = { onEpisode(episode.id) })
                }
                if (page.value.episodes.isEmpty()) item(key = "none") { Empty(stringResource(R.string.no_episodes), "") }
            }
        }
    }
}

@Composable
private fun AboutShow(show: Show, subscribing: Boolean, onSubscribe: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Artwork(show.imageUrl, 92.dp)
            Column {
                Text(show.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(show.author, style = MaterialTheme.typography.bodyMedium, color = muted)
            }
        }
        if (show.description.isNotEmpty()) {
            var whole by rememberSaveable { mutableStateOf(false) }
            Text(
                show.description,
                Modifier.padding(top = 6.dp).clickable { whole = !whole }.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = muted,
                maxLines = if (whole) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
            )
        }
        val shape = RoundedCornerShape(8.dp)
        val padding = Modifier.padding(top = 8.dp)
        if (show.subscribed) {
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
                EpisodeButtons(episode, actions.status(episode.id), Modifier.padding(top = 9.dp))
                Notes(episode.notes)
            }
        }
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
