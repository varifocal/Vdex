/*
 * Adapted from AOSP Android 17 QPR2 (android17-qpr2-release):
 * frameworks/base/packages/SystemUI/compose/core/src/com/android/compose/animation/Bounceable.kt
 *
 * Copyright (C) 2024 The Android Open Source Project
 * Licensed under the Apache License, Version 2.0 (the "License");
 */

package moe.n4tsu.dextop.plasma

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Stable
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Stable
internal interface AospBounceable {
    val bounce: Dp
    suspend fun animateExpansion() {}
    suspend fun animateToRest() {}
}

internal class AospBounceableImpl(
    private val bounceSize: Dp = 6.dp,
    private val animationSpec: AnimationSpec<Dp> = spring(dampingRatio = 0.6f, stiffness = 800f),
) : AospBounceable {
    private val bounceAnimatable = Animatable(0.dp, Dp.VectorConverter)

    override val bounce: Dp
        get() = bounceAnimatable.value

    override suspend fun animateExpansion() {
        bounceAnimatable.animateTo(bounceSize, animationSpec)
    }

    override suspend fun animateToRest() {
        waitUntil { bounceAnimatable.value > bounceSize * MINIMUM_BOUNCE_RATIO }
        bounceAnimatable.animateTo(0.dp, animationSpec)
    }

    private suspend fun waitUntil(condition: () -> Boolean) {
        val initialTimeMillis = withFrameMillis { it }
        while (!condition()) {
            val timeMillis = withFrameMillis { it }
            if (timeMillis - initialTimeMillis > MAX_WAIT_TIME_MILLIS) return
        }
    }

    private companion object {
        const val MINIMUM_BOUNCE_RATIO = 0.75f
        const val MAX_WAIT_TIME_MILLIS = 1_000L
    }
}

@Stable
internal fun Modifier.aospBounceable(
    bounceable: AospBounceable,
    previousBounceable: AospBounceable?,
    nextBounceable: AospBounceable?,
    orientation: Orientation = Orientation.Horizontal,
    bounceEnd: Boolean = nextBounceable != null,
    interactionSource: InteractionSource? = null,
): Modifier {
    val pressModifier =
        interactionSource?.let { AospBounceOnPressElement(bounceable, interactionSource) } ?: Modifier
    val bounceModifier = AospBounceableElement(
        bounceable,
        previousBounceable,
        nextBounceable,
        orientation,
        bounceEnd,
    )
    return this then pressModifier then bounceModifier
}

private data class AospBounceableElement(
    private val bounceable: AospBounceable,
    private val previousBounceable: AospBounceable?,
    private val nextBounceable: AospBounceable?,
    private val orientation: Orientation,
    private val bounceEnd: Boolean,
) : ModifierNodeElement<AospBounceableNode>() {
    override fun create() = AospBounceableNode(
        bounceable, previousBounceable, nextBounceable, orientation, bounceEnd,
    )

    override fun update(node: AospBounceableNode) {
        node.bounceable = bounceable
        node.previousBounceable = previousBounceable
        node.nextBounceable = nextBounceable
        node.orientation = orientation
        node.bounceEnd = bounceEnd
    }
}

private class AospBounceableNode(
    var bounceable: AospBounceable,
    var previousBounceable: AospBounceable?,
    var nextBounceable: AospBounceable?,
    var orientation: Orientation,
    var bounceEnd: Boolean = nextBounceable != null,
) : Modifier.Node(), LayoutModifierNode {
    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        if (orientation == Orientation.Horizontal && !constraints.hasFixedWidth) {
            val placeable = measurable.measure(constraints)
            return layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
        }
        if (orientation == Orientation.Vertical && !constraints.hasFixedHeight) {
            val placeable = measurable.measure(constraints)
            return layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
        }
        val idleSize = IntSize(constraints.maxWidth, constraints.maxHeight)
        var sizePrevious = 0f
        var sizeNext = 0f
        if (previousBounceable != null) {
            sizePrevious += bounceable.bounce.toPx() - previousBounceable!!.bounce.toPx()
        }
        if (nextBounceable != null) {
            sizeNext += bounceable.bounce.toPx() - nextBounceable!!.bounce.toPx()
        } else if (bounceEnd) {
            sizeNext += bounceable.bounce.toPx()
        }

        return when (orientation) {
            Orientation.Horizontal -> {
                val idleWidth = idleSize.width
                val animatedWidth = (idleWidth + sizePrevious + sizeNext).roundToInt().coerceAtLeast(1)
                val animatedConstraints = constraints.copy(minWidth = animatedWidth, maxWidth = animatedWidth)
                val placeable = measurable.measure(animatedConstraints)
                layout(idleWidth, placeable.height) {
                    placeable.placeRelative(-sizePrevious.roundToInt(), 0)
                }
            }
            Orientation.Vertical -> {
                val idleHeight = idleSize.height
                val animatedHeight = (idleHeight + sizePrevious + sizeNext).roundToInt().coerceAtLeast(1)
                val animatedConstraints = constraints.copy(minHeight = animatedHeight, maxHeight = animatedHeight)
                val placeable = measurable.measure(animatedConstraints)
                layout(placeable.width, idleHeight) {
                    placeable.placeRelative(0, -sizePrevious.roundToInt())
                }
            }
        }
    }
}

private data class AospBounceOnPressElement(
    val bounceable: AospBounceable,
    val interactionSource: InteractionSource,
) : ModifierNodeElement<AospBounceOnPressNode>() {
    override fun create() = AospBounceOnPressNode(bounceable, interactionSource)

    override fun update(node: AospBounceOnPressNode) {
        node.bounceable = bounceable
        if (node.interactionSource != interactionSource) {
            node.interactionSource = interactionSource
            node.launchCollectionJob()
        }
    }
}

private class AospBounceOnPressNode(
    var bounceable: AospBounceable,
    var interactionSource: InteractionSource,
) : Modifier.Node() {
    private var collectionJob: Job? = null

    override fun onAttach() {
        super.onAttach()
        launchCollectionJob()
    }

    override fun onDetach() {
        super.onDetach()
        collectionJob?.cancel()
        collectionJob = null
    }

    fun launchCollectionJob() {
        collectionJob?.cancel()
        collectionJob = coroutineScope.launch {
            val pressInteractions = mutableListOf<PressInteraction.Press>()
            interactionSource.interactions
                .map { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> pressInteractions.add(interaction)
                        is PressInteraction.Release -> pressInteractions.remove(interaction.press)
                        is PressInteraction.Cancel -> pressInteractions.remove(interaction.press)
                    }
                    pressInteractions.isNotEmpty()
                }
                .distinctUntilChanged()
                .collectLatest { pressed ->
                    if (pressed) {
                        launch { bounceable.animateExpansion() }
                    } else {
                        bounceable.animateToRest()
                    }
                }
        }
    }
}
