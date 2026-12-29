package io.github.pahwaranger.podcasts.playback

import android.content.Context
import android.media.AudioManager

/** How loud this device plays. */
interface Loudness {
    val max: Int
    var level: Int
}

class MusicLoudness(context: Context) : Loudness {
    private val audio = context.getSystemService(AudioManager::class.java)
    override val max get() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    override var level
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        set(value) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
}
