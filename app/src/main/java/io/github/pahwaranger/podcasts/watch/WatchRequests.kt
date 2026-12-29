package io.github.pahwaranger.podcasts.watch

import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.WearableListenerService
import io.github.pahwaranger.podcasts.PodcastsApp
import kotlinx.coroutines.async
import kotlinx.coroutines.tasks.asTask

/** Android starts the app for this when the watch asks for something, or has something to tell. */
class WatchRequests : WearableListenerService() {
    override fun onRequest(node: String, path: String, bytes: ByteArray): Task<ByteArray>? {
        val app = application as PodcastsApp
        val ask = bytes.takeIf { path == Paths.ASK }?.read<Ask>() ?: return null
        return app.scope.async { app.watch.answer(ask) }.asTask()
    }
}
