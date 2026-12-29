package io.github.pahwaranger.podcasts.playback

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.pahwaranger.podcasts.PodcastsApp
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Hands show pictures to Android Auto, which doesn't load them from the internet itself. */
class ShowArt : ContentProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Pictures are read-only")
        val file = uri.lastPathSegment?.toLongOrNull()?.let(::picture) ?: throw FileNotFoundException("No picture at $uri")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    /** Runs on a thread that Android keeps for this, so it can wait for the internet. */
    private fun picture(showId: Long): File? = runBlocking {
        val context = requireNotNull(context)
        val url = (context.applicationContext as PodcastsApp).dao.show(showId).first()?.imageUrl ?: return@runBlocking null
        val folder = File(context.cacheDir, "car-art").apply { mkdirs() }
        val file = File(folder, "$showId-${url.hashCode()}.jpg")
        if (file.exists()) return@runBlocking file
        val picture = load(context, url, SIZE) ?: return@runBlocking null
        // Written elsewhere first, so that nobody reads half a picture.
        val part = File.createTempFile("art", null, folder)
        part.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        file.takeIf { part.renameTo(it) }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        private const val SIZE = 400

        /** A show's picture, or null if it can't be loaded. */
        suspend fun load(context: Context, url: String, size: Int): Bitmap? {
            val request = ImageRequest.Builder(context).data(url).size(size).allowHardware(false).build()
            return SingletonImageLoader.get(context).execute(request).image?.toBitmap()
        }

        fun uri(context: Context, showId: Long): Uri = Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT)
            .authority("${context.packageName}.art").appendPath(showId.toString()).build()
    }
}
