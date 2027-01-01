package io.github.pahwaranger.podcasts

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.storage.StorageManager
import java.io.IOException

/** The phone's storage in bytes, as its own settings count it. */
data class Storage(val total: Long, val free: Long) {
    /** About thirty more episodes would fill it. */
    val nearlyFull get() = free < 2_000_000_000

    companion object {
        /** Slow. Null if Android can't say. */
        fun of(context: Context): Storage? = try {
            val stats = context.getSystemService(StorageStatsManager::class.java)
            Storage(stats.getTotalBytes(StorageManager.UUID_DEFAULT), stats.getFreeBytes(StorageManager.UUID_DEFAULT)).takeIf { it.total > 0 }
        } catch (_: IOException) {
            null
        }
    }
}
