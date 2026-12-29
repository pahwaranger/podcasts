package io.github.pahwaranger.podcasts.data

import kotlinx.serialization.Serializable

/** A run of ads in a downloaded episode. */
@Serializable
data class AdBreak(val startMs: Long, val endMs: Long)

/** What to do about the ads that were found in a downloaded episode. */
enum class AdChoice { BUTTON, SKIP, PLAY }
