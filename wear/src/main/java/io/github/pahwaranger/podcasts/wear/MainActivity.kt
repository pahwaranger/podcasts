package io.github.pahwaranger.podcasts.wear

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import io.github.pahwaranger.podcasts.wear.ui.HOME
import io.github.pahwaranger.podcasts.wear.ui.PLAYER
import io.github.pahwaranger.podcasts.wear.ui.QUEUE
import io.github.pahwaranger.podcasts.wear.ui.WatchRoot
import io.github.pahwaranger.podcasts.wear.ui.WatchTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    /** What the tile or the watch face was tapped for. */
    private var tapped by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as WatchApp
        val model = app.model
        if (savedInstanceState == null) tapped = intent.toOpen() ?: START
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { model.look() } }
        setContent {
            val navigation = rememberSwipeDismissableNavController()
            LaunchedEffect(tapped) {
                val open = tapped ?: return@LaunchedEffect
                tapped = null
                // The app may only just have started, and not know what plays yet.
                val now = withTimeoutOrNull(3_000) { model.now.filterNotNull().first() }
                when (open) {
                    QUEUE -> navigation.navigate(QUEUE) { popUpTo(HOME) }
                    PLAY -> if (now != null) {
                        if (!now.playing) model.play(now.episode.id)
                        if (model.waiting.value == null) navigation.navigate(PLAYER) { popUpTo(HOME) }
                    }
                    PLAYER -> if (now != null) {
                        model.showPhone()
                        navigation.navigate(PLAYER) { popUpTo(HOME) }
                    }
                    else -> if (now?.playing == true) navigation.navigate(PLAYER) { popUpTo(HOME) }
                }
            }
            WatchTheme { WatchRoot(model, app.version, app.keeper.saving, app.updater, navigation) }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as WatchApp).run {
            onScreen = true
            lookForUpdatesNow()
        }
    }

    override fun onStop() {
        (application as WatchApp).onScreen = false
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tapped = intent.toOpen()
    }

    private fun Intent.toOpen() = if (action == REMOTE_MEDIA) PLAYER else getStringExtra(OPEN)

    companion object {
        /** The name of what to open: [QUEUE] or [PLAY]. */
        const val OPEN = "open"
        const val PLAY = "play"

        /** The player if something plays, and otherwise home. */
        const val START = "start"

        /** Wear OS opens the app with this for what plays on the phone. */
        const val REMOTE_MEDIA = "com.google.wear.services.media.action.REMOTE_MEDIA_ACTIVITY"
    }
}
