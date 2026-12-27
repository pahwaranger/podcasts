package io.github.pahwaranger.podcasts.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.unveilIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigationevent.NavigationEvent

private const val MOVE_MS = 300

/** How far into a back swipe the page starts to leave. Until then it only shrinks. */
private const val LEAVES_AT = 0.6f

/** The curve and the 90% size that Android asks of a full page in a back swipe. */
private val Shrink = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
private const val SHRUNK = 0.9f
private val Leave = Easing { ((it - LEAVES_AT) / (1 - LEAVES_AT)).coerceIn(0f, 1f) }

/** Follows the finger a little at first, then moves off the screen. */
private val FollowThenLeave = Easing { 0.03f * Shrink.transform(it) + 0.97f * FastOutLinearInEasing.transform(Leave.transform(it)) }

/**
 * A screen with a solid background, so nothing shows through while two of them overlap. Its corners are round while it
 * leaves. Every screen has to be added with this rather than with [composable].
 */
fun NavGraphBuilder.page(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry ->
    val corner by transition.animateDp({ tween(MOVE_MS, easing = Shrink) }, label = "corner") {
        if (it == EnterExitState.PostExit) 28.dp else 0.dp
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                shape = RoundedCornerShape(corner)
                clip = corner > 0.dp
            }
            .background(MaterialTheme.colorScheme.surface),
    ) { content(entry) }
}

/** The page underneath in a back swipe: in place from the start, and dimmed until the page on top leaves. */
fun revealed(): EnterTransition = unveilIn(tween(MOVE_MS, easing = Leave), initialColor = Color.Black.copy(alpha = 0.3f))

/** The page on top in a back swipe. */
fun swipedAway(edge: Int): ExitTransition {
    val direction = if (edge == NavigationEvent.EDGE_RIGHT) -1 else 1
    return scaleOut(tween(MOVE_MS, easing = Shrink), targetScale = SHRUNK) +
        slideOutHorizontally(tween(MOVE_MS, easing = FollowThenLeave)) { direction * it }
}

/** Tabs move the way they are laid out in the bar: [steps] is how many places to the end the new one is. */
fun AnimatedContentTransitionScope<*>.tabEnters(steps: Int): EnterTransition =
    slideIntoContainer(if (steps > 0) SlideDirection.Start else SlideDirection.End, tween(MOVE_MS))

fun AnimatedContentTransitionScope<*>.tabLeaves(steps: Int): ExitTransition =
    slideOutOfContainer(if (steps > 0) SlideDirection.Start else SlideDirection.End, tween(MOVE_MS))
