package io.github.pahwaranger.podcasts

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.pahwaranger.podcasts.ui.PodcastsRoot
import io.github.pahwaranger.podcasts.ui.PodcastsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { PodcastsTheme { PodcastsRoot() } }
    }
}
