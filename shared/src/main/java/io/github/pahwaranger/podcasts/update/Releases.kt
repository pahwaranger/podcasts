package io.github.pahwaranger.podcasts.update

import java.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A version such as "0.21.1", where a missing number counts as 0. */
data class Version(val major: Int, val minor: Int, val patch: Int) : Comparable<Version> {
    override fun compareTo(other: Version) = compareValuesBy(this, other, Version::major, Version::minor, Version::patch)

    /** How big a step it is from this version to a [newer] one. */
    fun stepTo(newer: Version) = when {
        newer.major != major -> AutoUpdate.MAJOR
        newer.minor != minor -> AutoUpdate.MINOR
        else -> AutoUpdate.PATCH
    }

    companion object {
        /** Null if [name] isn't a version. */
        fun of(name: String): Version? {
            val numbers = name.split('.').map { it.toIntOrNull()?.takeIf { number -> number >= 0 } ?: return null }
            if (numbers.size > 3) return null
            return Version(numbers[0], numbers.getOrElse(1) { 0 }, numbers.getOrElse(2) { 0 })
        }
    }
}

/** The biggest step that installs by itself. Each one includes those before it. */
@Serializable
enum class AutoUpdate { OFF, PATCH, MINOR, MAJOR }

/** A published app. [sha256] is null if GitHub doesn't say. */
data class Release(val name: String, val version: Version, val url: String, val size: Long, val sha256: String?)

/** Reads GitHub's list of releases. */
object Releases {
    @Serializable
    private class Listed(val draft: Boolean = false, val prerelease: Boolean = false, val assets: List<Asset> = emptyList())

    @Serializable
    private class Asset(
        val name: String, val size: Long, @SerialName("browser_download_url") val url: String, val digest: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The apps whose files are named [app], a dash and the version. A release of the phone app has the watch app too, with a
     * version of its own, so the file's name counts and not the release's.
     */
    fun read(list: String, app: String): List<Release> {
        val listed = try {
            json.decodeFromString<List<Listed>>(list)
        } catch (e: SerializationException) {
            throw IOException("Unexpected answer from GitHub", e)
        }
        return listed.filter { !it.draft && !it.prerelease }.flatMap { it.assets }.mapNotNull { asset ->
            if (!asset.name.startsWith("$app-") || !asset.name.endsWith(".apk")) return@mapNotNull null
            val name = asset.name.removePrefix("$app-").removeSuffix(".apk")
            val sha256 = asset.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
            Release(name, Version.of(name) ?: return@mapNotNull null, asset.url, asset.size, sha256)
        }
    }
}

/** What to do about the releases there are: which to [install] unasked, and which to only [offer]. */
data class Plan(val install: Release?, val offer: Release?) {
    companion object {
        fun of(releases: List<Release>, installed: Version, auto: AutoUpdate): Plan {
            val newer = releases.filter { it.version > installed }
            val install = newer.filter { installed.stepTo(it.version) <= auto }.maxByOrNull { it.version }
            return Plan(install, newer.maxByOrNull { it.version }.takeIf { it != install })
        }
    }
}
