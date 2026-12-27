package io.github.pahwaranger.podcasts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.feedKey
import io.github.pahwaranger.podcasts.directory.FoundEpisode
import io.github.pahwaranger.podcasts.directory.FoundShow

/** What rows of shows and episodes from the directory need to know and do. */
class FoundActions(
    val subscribed: Set<String>,
    val subscribing: Set<String>,
    /** The stored episode that a found one is, if it is playing, queued or downloaded. */
    val stored: (FoundEpisode) -> Episode?,
    val episodes: EpisodeActions,
    val now: Long,
    val onShow: (feedUrl: String) -> Unit,
    val onSubscribe: (feedUrl: String) -> Unit,
    /** Stores the episode if need be, then does something with its id. */
    val withEpisode: (FoundEpisode, (Long) -> Unit) -> Unit,
    val onOpen: (Long) -> Unit,
)

@Composable
fun ExploreScreen(model: ExploreViewModel, actions: FoundActions, onSettings: () -> Unit, onSearch: () -> Unit) {
    val popular by model.popular.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.loadPopular() }
    Column(Modifier.fillMaxSize()) {
        MainBar(onSettings)
        LazyColumn(Modifier.fillMaxSize().testTag("explore")) {
            item {
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Row(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 11.dp).fillMaxWidth().heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onSearch)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)).padding(horizontal = 21.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_search), null, Modifier.size(20.dp), muted)
                    Text(stringResource(R.string.search_podcasts), style = MaterialTheme.typography.bodyLarge, color = muted)
                }
            }
            when (val state = popular) {
                null, Load.Loading -> item { Loading() }
                Load.Failed -> item { Failed(stringResource(R.string.popular_failed), model::loadPopular) }
                is Load.Done -> {
                    if (state.value.isEmpty) return@LazyColumn
                    item { Tiles(R.string.popular, state.value.shows, actions, canSubscribe = true) }
                    items(state.value.episodes, key = { it.audioUrl }) { FoundCard(it, actions) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(model: ExploreViewModel, actions: FoundActions, onBack: () -> Unit, onAddByRss: () -> Unit) {
    val results by model.results.collectAsStateWithLifecycle()
    val recent by model.recentSearches.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Coming back from a show, the results matter more than the keyboard.
    LaunchedEffect(Unit) { if (model.query.text.isEmpty()) focus.requestFocus() }
    val kept = FoundActions(
        actions.subscribed, actions.subscribing, actions.stored, actions.episodes, actions.now,
        onShow = { model.keepSearch(); actions.onShow(it) },
        onSubscribe = { model.keepSearch(); actions.onSubscribe(it) },
        withEpisode = { found, action -> model.keepSearch(); actions.withEpisode(found, action) },
        onOpen = actions.onOpen,
    )
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                val label = stringResource(R.string.search_podcasts)
                BasicTextField(
                    state = model.query,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
                    textStyle = MaterialTheme.typography.titleLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { focusManager.clearFocus() },
                    decorator = { field ->
                        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                            if (model.query.text.isEmpty()) {
                                Text(
                                    label, style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            field()
                        }
                    },
                )
            },
            navigationIcon = { IconAction(R.drawable.ic_arrow_back, stringResource(R.string.back), onClick = onBack) },
            actions = {
                if (model.query.text.isNotEmpty()) {
                    IconAction(R.drawable.ic_close, stringResource(R.string.clear_search)) {
                        model.query.clearText()
                        focus.requestFocus()
                    }
                }
            },
        )
        when (val state = results) {
            null -> RecentSearchList(recent) {
                model.query.setTextAndPlaceCursorAtEnd(it)
                focusManager.clearFocus()
            }
            Load.Loading -> Loading()
            Load.Failed -> Failed(stringResource(R.string.search_failed), model::searchAgain)
            is Load.Done -> {
                if (state.value.isEmpty) {
                    Empty(stringResource(R.string.nothing_found), stringResource(R.string.nothing_found_body)) {
                        EmptyAction(R.drawable.ic_add_link, stringResource(R.string.add_by_rss), main = false, onClick = onAddByRss)
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize().testTag("results")) {
                        if (state.value.shows.isNotEmpty()) item { Tiles(R.string.show_results, state.value.shows, kept) }
                        items(state.value.episodes, key = { it.audioUrl }) { FoundCard(it, kept) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentSearchList(searches: List<String>, onPick: (String) -> Unit) {
    if (searches.isEmpty()) return
    LazyColumn(Modifier.fillMaxSize()) {
        item { SectionTitle(R.string.recent_searches) }
        items(searches) { search ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 57.dp).clickable { onPick(search) }.padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(painterResource(R.drawable.ic_history), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(search, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SectionTitle(text: Int) = Box(
    Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 24.dp), contentAlignment = Alignment.CenterStart,
) {
    Text(stringResource(text), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Tiles(title: Int, shows: List<FoundShow>, actions: FoundActions, canSubscribe: Boolean = false) {
    Column {
        SectionTitle(title)
        LazyRow(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(shows, key = { it.feedUrl }) { show ->
                Box(Modifier.width(92.dp)) {
                    Column(Modifier.clickable { actions.onShow(show.feedUrl) }) {
                        Artwork(show.imageUrl, 92.dp)
                        Text(
                            show.title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            show.author, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (canSubscribe) SubscribeDot(show, actions)
                }
            }
        }
    }
}

/** The small round button on a cover. It looks 32 dp wide, inside a 48 dp touch area. */
@Composable
private fun SubscribeDot(show: FoundShow, actions: FoundActions) {
    val key = feedKey(show.feedUrl)
    val on = key in actions.subscribed
    val label = stringResource(if (on) R.string.unsubscribe_from else R.string.subscribe_to, show.title)
    Box(
        Modifier.offset(48.dp, 48.dp).size(48.dp).clip(CircleShape)
            .clickable(role = Role.Button) { actions.onSubscribe(show.feedUrl) }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(32.dp).background(MaterialTheme.colorScheme.surface, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (key in actions.subscribing) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    painterResource(if (on) R.drawable.ic_check else R.drawable.ic_add), null, Modifier.size(22.dp),
                    MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun FoundCard(found: FoundEpisode, actions: FoundActions) = EpisodeCard(
    remember(found) { found.toRow() },
    actions.episodes.status(actions.stored(found)?.id) { action -> actions.withEpisode(found, action) },
    actions.now,
    onShow = { actions.onShow(found.feedUrl) },
    onOpen = { actions.withEpisode(found, actions.onOpen) },
)
