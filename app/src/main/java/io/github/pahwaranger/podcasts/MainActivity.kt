package io.github.pahwaranger.podcasts

import android.app.SearchManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pahwaranger.podcasts.playback.spoken
import io.github.pahwaranger.podcasts.ui.PodcastsRoot
import io.github.pahwaranger.podcasts.ui.PodcastsTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) follow(intent)
        val theme = (application as PodcastsApp).settings.theme.flow
        setContent {
            val chosen by theme.collectAsStateWithLifecycle()
            val dark = when (chosen) {
                Theme.SYSTEM -> isSystemInDarkTheme()
                Theme.LIGHT -> false
                Theme.DARK -> true
            }
            // Keeps the clock and battery readable when the app is dark and the phone isn't, or the other way around.
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                )
            }
            PodcastsTheme(dark) { PodcastsRoot() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    override fun onStart() {
        super.onStart()
        (application as PodcastsApp).run {
            onScreen = true
            updater.checkQuietly()
        }
    }

    override fun onStop() {
        (application as PodcastsApp).onScreen = false
        super.onStop()
    }

    private fun follow(intent: Intent) {
        if (intent.action == SHOW_UPDATE) (application as PodcastsApp).showUpdate.value = true
        playSpoken(intent)
    }

    /** "Play The Daily on Podcasts", said to the phone. A car asks the player directly. */
    private fun playSpoken(intent: Intent) {
        if (intent.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        val app = application as PodcastsApp
        app.scope.launch {
            app.dao.spoken(intent.getStringExtra(SearchManager.QUERY).orEmpty())?.let { app.playback.play(it.episode.id) }
        }
    }

    companion object {
        const val SHOW_UPDATE = "io.github.pahwaranger.podcasts.SHOW_UPDATE"

        /** Android's own colours behind its three navigation buttons. */
        private val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        private val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
