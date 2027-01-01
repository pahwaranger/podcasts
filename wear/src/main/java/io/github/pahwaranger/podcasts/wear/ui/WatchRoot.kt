package io.github.pahwaranger.podcasts.wear.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import io.github.pahwaranger.podcasts.update.Updater
import io.github.pahwaranger.podcasts.wear.Problem
import io.github.pahwaranger.podcasts.wear.R
import io.github.pahwaranger.podcasts.wear.Saving
import io.github.pahwaranger.podcasts.wear.WatchModel
import kotlinx.coroutines.flow.StateFlow

const val HOME = "home"
const val PLAYER = "player"
const val QUEUE = "queue"
const val NEW = "new"
const val SHOWS = "shows"
const val MORE = "more"
const val SPEED = "speed"
const val SLEEP = "sleep"
const val PLAY_ON = "play-on"
const val HEADPHONES = "headphones"
const val SAVING = "saving"
private const val EPISODE = "episode"
private const val SHOW = "show"

fun episodeRoute(id: Long) = "$EPISODE/$id"
fun showRoute(id: Long) = "$SHOW/$id"

/** The whole app. Swiping right goes back, as everywhere on a watch. */
@Composable
fun WatchRoot(
    model: WatchModel, version: String, saving: StateFlow<Saving?>, updater: Updater,
    navigation: NavHostController = rememberSwipeDismissableNavController(),
    time: @Composable () -> Unit = { TimeText() },
) {
    val context = LocalContext.current
    val underWay by saving.collectAsStateWithLifecycle()
    val update by updater.state.collectAsStateWithLifecycle()
    val waiting by model.waiting.collectAsStateWithLifecycle()
    fun go(route: String) = navigation.navigate(route) { launchSingleTop = true }

    /** Goes to the player, and not back to where you picked the episode. */
    fun player() = navigation.navigate(PLAYER) {
        popUpTo(HOME)
        launchSingleTop = true
    }

    fun play(id: Long) {
        model.play(id)
        if (model.waiting.value == null) player()
    }

    // You allow it in the watch's settings, or from a computer.
    var allowUpdates by remember { mutableStateOf(false) }
    LifecycleResumeEffect(updater) {
        allowUpdates = !updater.mayInstall
        onPauseOrDispose {}
    }

    // Android holds apps back once the screen is off, and a download with them.
    val view = LocalView.current
    DisposableEffect(view, update.updating) {
        view.keepScreenOn = update.updating
        onDispose { view.keepScreenOn = false }
    }

    fun update() {
        if (!allowUpdates) return updater.update()
        try {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()))
        } catch (_: ActivityNotFoundException) {
            // This watch has no such setting, so Android has to ask.
            updater.update()
        }
    }

    LaunchedEffect(model) {
        model.problems.collect {
            Toast.makeText(context, if (it == Problem.NO_ANSWER) R.string.no_answer else R.string.not_saved, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(waiting) {
        if (waiting != null) go(HEADPHONES)
        // They are connected, and it plays.
        else if (navigation.currentDestination?.route == HEADPHONES) player()
    }
    AppScaffold(timeText = time) {
        SwipeDismissableNavHost(navigation, HOME) {
            composable(HOME) { HomeScreen(model, version, underWay, update, allowUpdates, ::update, ::go) }
            composable(PLAYER) { PlayerScreen(model, ::go) }
            composable(QUEUE) { QueueScreen(model, ::go, ::play) }
            composable(NEW) { NewEpisodesScreen(model, ::go) }
            composable(SHOWS) { ShowsScreen(model, ::go) }
            composable("$SHOW/{id}") { ShowScreen(model, it.id(), ::go) }
            composable("$EPISODE/{id}") { EpisodeScreen(model, it.id(), ::play) }
            composable(MORE) { MoreScreen(model, ::go) }
            composable(SPEED) { SpeedScreen(model) }
            composable(SLEEP) { SleepScreen(model) { player() } }
            composable(PLAY_ON) { PlayOnScreen(model) { if (model.waiting.value == null) player() } }
            composable(HEADPHONES) {
                // Going back means never mind.
                DisposableEffect(Unit) { onDispose { model.waiting.value = null } }
                HeadphonesScreen()
            }
            composable(SAVING) { SavingScreen(underWay) }
        }
    }
}

private fun androidx.navigation.NavBackStackEntry.id() = arguments?.getString("id")?.toLongOrNull() ?: 0
