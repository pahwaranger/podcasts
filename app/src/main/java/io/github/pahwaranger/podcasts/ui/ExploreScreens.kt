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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
    /** The stored episode that a found one is, if it is playing, queued, downloaded, started or played. */
    val stored: (FoundEpisode) -> Episode?,
    val episodes: EpisodeActions,
    val now: Long,
    val onShow: (feedUrl: String) -> Unit,
    val onSubscribe: (feedUrl: String) -> Unit,
    /** Stores the episode if need be, then does something with its id. */
    val withEpisode: (FoundEpisode, (Long) -> Unit) -> Unit,
    val onOpen: (Long) -> Unit,
    val onUnplayed: (Long) -> Unit,
)

/** How many popular shows Explore lists, and how many episodes. */
private const val POPULAR_SHOWN = 20

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreScreen(model: ExploreViewModel, actions: FoundActions, onSearch: () -> Unit, onMore: () -> Unit) {
    val popular by model.popular.collectAsStateWithLifecycle()
    val refreshing by model.refreshing.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.loadPopular() }
    val found = (popular as? Load.Done)?.value?.found
    val unplayed = found?.episodes.orEmpty().filter { actions.stored(it)?.played != true }.take(POPULAR_SHOWN)
    // Makes up for the episodes you have played.
    LaunchedEffect(popular, unplayed.size, refreshing) { if (!refreshing && unplayed.size < POPULAR_SHOWN) model.loadMorePopular() }
    Column(Modifier.fillMaxSize()) {
        MainBar()
        PullToRefreshBox(refreshing, model::refreshPopular, Modifier.fillMaxSize()) {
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
                        if (state.value.found.isEmpty) return@LazyColumn
                        item { Tiles(R.string.popular, state.value.found.shows.take(POPULAR_SHOWN), actions, canSubscribe = true, onMore) }
                        items(unplayed, key = { it.audioUrl }) { FoundCard(it, actions) }
                    }
                }
            }
        }
    }
}

/** The whole chart of popular shows, which gets longer as you scroll. */
@Composable
fun PopularScreen(model: ExploreViewModel, actions: FoundActions, onBack: () -> Unit) {
    val popular by model.popular.collectAsStateWithLifecycle()
    val more by model.morePopular.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.loadPopular() }
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.popular), onBack)
        when (val state = popular) {
            null, Load.Loading -> Loading()
            Load.Failed -> Failed(stringResource(R.string.popular_failed), model::loadPopular)
            is Load.Done -> {
                val (found, left) = state.value
                val grid = rememberLazyGridState()
                val nearEnd by remember(found) {
                    derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= found.shows.size - LOAD_AHEAD }
                }
                LaunchedEffect(nearEnd, left) { if (nearEnd) model.loadMorePopular() }
                LazyVerticalGrid(
                    GridCells.Adaptive(120.dp), Modifier.fillMaxSize().testTag("popular"), grid, PaddingValues(top = 11.dp, bottom = 11.dp),
                ) {
                    items(found.shows, key = { it.feedUrl }) { show ->
                        ShowTile(show, 114.dp, actions, canSubscribe = true, Modifier.padding(start = 11.dp, end = 11.dp, bottom = 18.dp), ranked = true)
                    }
                    if (left.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().heightIn(min = 72.dp), contentAlignment = Alignment.Center) {
                                if (more == Load.Failed) {
                                    EmptyAction(R.drawable.ic_replay, stringResource(R.string.try_again), main = false) { model.loadMorePopular(retry = true) }
                                } else CircularProgressIndicator()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** How many shows before the end of the list the next ones start to load. */
private const val LOAD_AHEAD = 12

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
        onUnplayed = actions.onUnplayed,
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
private fun Tiles(title: Int, shows: List<FoundShow>, actions: FoundActions, canSubscribe: Boolean = false, onMore: (() -> Unit)? = null) {
    Column {
        Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionTitle(title) }
            if (onMore != null) TextButton(onMore) { Text(stringResource(R.string.see_more)) }
        }
        LazyRow(
            // Back to the start when another show comes first. It would be out of view, before the one that was.
            state = rememberSaveable(shows.firstOrNull()?.feedUrl, saver = LazyListState.Saver) { LazyListState() },
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(shows, key = { it.feedUrl }) { ShowTile(it, 92.dp, actions, canSubscribe) }
        }
    }
}

@Composable
private fun ShowTile(
    show: FoundShow, size: Dp, actions: FoundActions, canSubscribe: Boolean, modifier: Modifier = Modifier, ranked: Boolean = false,
) {
    Box(modifier.width(size)) {
        Column(Modifier.clickable { actions.onShow(show.feedUrl) }) {
            Artwork(show.imageUrl, size)
            Text(
                show.title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                show.author, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (canSubscribe) SubscribeDot(show, actions, Modifier.offset(size - 44.dp, size - 44.dp))
        if (ranked && show.rank != null) RankBadge(show.rank, Modifier.offset((-7).dp, (-7).dp))
    }
}

/** A place in the chart. It hangs off the corner, to hide as little of the cover as it can. */
@Composable
private fun RankBadge(rank: Int, modifier: Modifier) {
    val label = stringResource(R.string.chart_rank, rank)
    Box(
        modifier.background(MaterialTheme.colorScheme.surface, CircleShape).padding(3.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape).heightIn(min = 28.dp).widthIn(min = 28.dp).padding(horizontal = 8.dp)
            .clearAndSetSemantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text("$rank", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleSmall)
    }
}

/** The small round button on a cover. It looks 34 dp wide with its ring, which sets it off from any cover, inside a 48 dp touch area. */
@Composable
private fun SubscribeDot(show: FoundShow, actions: FoundActions, modifier: Modifier) {
    val key = feedKey(show.feedUrl)
    val on = key in actions.subscribed
    val label = stringResource(if (on) R.string.unsubscribe_from else R.string.subscribe_to, show.title)
    Box(
        modifier.size(48.dp).clip(CircleShape)
            .clickable(role = Role.Button) { actions.onSubscribe(show.feedUrl) }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val ink = if (on) onDoneColor else MaterialTheme.colorScheme.onPrimary
        Box(
            Modifier.size(34.dp).background(MaterialTheme.colorScheme.surface, CircleShape).padding(2.dp)
                .background(if (on) doneColor else MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (key in actions.subscribing) {
                CircularProgressIndicator(Modifier.size(18.dp), color = ink, strokeWidth = 2.dp)
            } else {
                Icon(painterResource(if (on) R.drawable.ic_check_bold else R.drawable.ic_add_bold), null, Modifier.size(24.dp), ink)
            }
        }
    }
}

/** A completed episode looks as it does on its show's page. Explore leaves those out, so only a search finds them. */
@Composable
private fun FoundCard(found: FoundEpisode, actions: FoundActions) {
    val stored = actions.stored(found)
    EpisodeCard(
        remember(found, stored) { found.toRow(stored) },
        actions.episodes.status(stored?.id) { action -> actions.withEpisode(found, action) },
        actions.now,
        onShow = { actions.onShow(found.feedUrl) },
        onOpen = { actions.withEpisode(found, actions.onOpen) },
        onUnplayed = stored?.let { { actions.onUnplayed(it.id) } },
    )
}
