package moe.n4tsu.dextop.plasma

import android.view.animation.PathInterpolator
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut

/**
 * Motion curves and spring specs ported from AOSP Android 17 QPR2
 * (frameworks/base/packages/SystemUI/compose/core/.../animation/Easings.kt
 * and Material 3 Expressive motion tokens).
 */
internal object AospEasings {
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val StandardAccelerate = CubicBezierEasing(0.3f, 0f, 1f, 1f)
    val StandardDecelerate = CubicBezierEasing(0f, 0f, 0f, 1f)
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val PredictiveBack = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
}

internal object AospMotion {
    val VIEW_EMPHASIZED_DECELERATE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    val VIEW_EMPHASIZED_ACCELERATE = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
    val VIEW_STANDARD_DECELERATE = PathInterpolator(0f, 0f, 0f, 1f)

    fun <T> spatialExpressive(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.8f,
        stiffness = 380f,
    )

    fun <T> spatialFast(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.8f,
        stiffness = 800f,
    )

    fun <T> spatialSlow(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.8f,
        stiffness = 200f,
    )

    fun <T> effectsFast(): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 1600f,
    )

    fun subPageTransition(): ContentTransform = ContentTransform(
        targetContentEnter = fadeIn(tween(180, easing = AospEasings.EmphasizedDecelerate)) +
            scaleIn(
                initialScale = 0.96f,
                animationSpec = tween(220, easing = AospEasings.EmphasizedDecelerate),
            ),
        initialContentExit = fadeOut(tween(110, easing = AospEasings.EmphasizedAccelerate)) +
            scaleOut(
                targetScale = 0.98f,
                animationSpec = tween(120, easing = AospEasings.EmphasizedAccelerate),
            ),
        sizeTransform = SizeTransform(clip = false),
    )
}
