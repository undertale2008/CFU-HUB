package com.campushub.core.designsystem

// Adapted from mochi-compose's OffsetOverscrollEffect, which in turn adapts
// Cresto / Glasense Overscroll by Kyant & Nevoit (Apache-2.0).
// Source: https://github.com/feice11/mochi-compose
// Original: https://github.com/Nevodev/Cresto
// Kept: viewport-sized exponential rubber band, reverse drag by visible distance,
// spring/fling handoff, isInProgress=false.
// Removed: desktop wheel handling and pointer gesture gating not needed on phones.

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

@Composable
fun CampusOverscrollHost(content: @Composable () -> Unit) {
    val animationScope = rememberCoroutineScope()
    val factory = remember(animationScope) { CampusOverscrollFactory(animationScope) }
    CompositionLocalProvider(LocalOverscrollFactory provides factory, content = content)
}

private class CampusOverscrollFactory(
    private val animationScope: CoroutineScope,
) : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect =
        CampusOverscrollEffect(animationScope)

    override fun equals(other: Any?): Boolean =
        other is CampusOverscrollFactory && other.animationScope === animationScope

    override fun hashCode(): Int = System.identityHashCode(animationScope)
}

private class CampusOverscrollEffect(
    private val animationScope: CoroutineScope,
) : OverscrollEffect {
    private var offset by mutableStateOf(Offset.Zero)
    private var viewport by mutableStateOf(Size.Zero)
    private var axis by mutableStateOf(Axis.None)
    private var springJob: Job? = null
    private var flingToScrollOffset = Offset.Zero
    private var invalidatePlacementCallback: (() -> Unit)? = null
    private var userInputActive = false

    /** The visual offset that is actually drawn, not the raw drag distance. */
    private val visibleOffset: Offset
        get() {
            val distance = axisDistance()
            if (distance <= 0f || !distance.isFinite()) return Offset.Zero
            val value = computeOffset(offset.toFloat(), distance)
            return (if (abs(value) < 0.05f) 0f else value).toOffset()
        }

    private val hasVisibleOffset by derivedStateOf { visibleOffset != Offset.Zero }

    override val isInProgress: Boolean = false

    override val node: Modifier.Node = object : Modifier.Node(), LayoutModifierNode {
        // Offset changes are pushed through invalidatePlacement() below. Keeping this false
        // avoids invalidating measurement on every spring frame.
        override val shouldAutoInvalidate: Boolean = false

        override fun onAttach() {
            super.onAttach()
            invalidatePlacementCallback = { invalidatePlacement() }
        }

        override fun onDetach() {
            invalidatePlacementCallback = null
            springJob?.cancel()
            springJob = null
            offset = Offset.Zero
            flingToScrollOffset = Offset.Zero
            super.onDetach()
        }

        override fun MeasureScope.measure(
            measurable: Measurable,
            constraints: Constraints,
        ): MeasureResult {
            val placeable = measurable.measure(constraints)
            val nextViewport = Size(placeable.width.toFloat(), placeable.height.toFloat())
            if (viewport != nextViewport) viewport = nextViewport
            return layout(placeable.width, placeable.height) {
                if (!hasVisibleOffset) {
                    placeable.place(0, 0)
                } else {
                    val translated = visibleOffset
                    placeable.placeWithLayer(0, 0) {
                        translationX = translated.x
                        translationY = translated.y
                    }
                }
            }
        }
    }

    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset {
        if (!delta.x.isFinite() || !delta.y.isFinite()) return Offset.Zero
        if ((axis == Axis.None || (offset == Offset.Zero && flingToScrollOffset == Offset.Zero)) &&
            delta != Offset.Zero
        ) {
            axis = if (abs(delta.y) >= abs(delta.x)) Axis.Vertical else Axis.Horizontal
        }

        val isUserInput = source == NestedScrollSource.UserInput
        if (isUserInput) {
            userInputActive = true
            springJob?.cancel()
            springJob = null
        }

        var unconsumed = delta + flingToScrollOffset
        flingToScrollOffset = Offset.Zero

        if (offset != Offset.Zero) {
            unconsumed -= if (isUserInput) {
                consumeOffsetByHand(unconsumed)
            } else {
                consumeOffset(unconsumed)
            }
            if (unconsumed == Offset.Zero) return delta
        }

        unconsumed -= performScroll(unconsumed)
        if (abs(unconsumed.x) < ScrollResidue && abs(unconsumed.y) < ScrollResidue) return delta

        if (isUserInput) {
            unconsumed -= consumeOffset(unconsumed)
        }

        return delta - unconsumed
    }

    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity,
    ) {
        userInputActive = false
        springJob?.cancel()
        springJob = null
        val safeVelocity = Velocity(
            if (velocity.x.isFinite()) velocity.x else 0f,
            if (velocity.y.isFinite()) velocity.y else 0f,
        )

        try {
            if ((axis == Axis.None || offset == Offset.Zero) && safeVelocity != Velocity.Zero) {
                axis = if (abs(safeVelocity.y) >= abs(safeVelocity.x)) {
                    Axis.Vertical
                } else {
                    Axis.Horizontal
                }
            }

            var unconsumed = safeVelocity

            if (offset != Offset.Zero) {
                val startOffset = offset.toFloat()
                val initialVelocity = safeVelocity.toFloat()
                val handOffOnZeroCross = initialVelocity * startOffset < 0f
                val settleJob = CoroutineScope(currentCoroutineContext()).launch {
                    if (handOffOnZeroCross) {
                        AnimationState(startOffset, initialVelocity)
                            .animateTo(0f, animationSpec()) {
                                unconsumed = unconsumed.copyWith(this.velocity)
                                var unconsumedOffset = value.toOffset() - offset
                                unconsumedOffset -= consumeOffset(unconsumedOffset)
                                if (offset.toFloat() == 0f) {
                                    flingToScrollOffset = unconsumedOffset
                                    cancelAnimation()
                                }
                            }
                    } else {
                        unconsumed = unconsumed.copyWith(0f)
                        AnimationState(startOffset, initialVelocity)
                            .animateTo(0f, animationSpec()) {
                                updateOffset(offset.copyWith(value))
                            }
                    }
                    if (abs(offset.toFloat()) < 0.5f) updateOffset(offset.copyWith(0f))
                }
                springJob = settleJob
                settleJob.join()
                if (springJob === settleJob) springJob = null
                if (offset.toFloat() != 0f) unconsumed = unconsumed.copyWith(0f)
            }

            unconsumed -= performFling(unconsumed)
            if (userInputActive) return

            val remainingVelocity = unconsumed.toFloat().let { if (it.isFinite()) it else 0f }
            if (remainingVelocity != 0f) {
                val bounceJob = CoroutineScope(currentCoroutineContext()).launch {
                    if (offset.toFloat() == 0f) {
                        updateOffset(
                            animationSpec().vectorize(Float.VectorConverter).getValueFromNanos(
                                FrameTimeNanos,
                                AnimationVector(0f),
                                AnimationVector(0f),
                                AnimationVector(remainingVelocity),
                            ).value.toOffset(),
                        )
                    }
                    AnimationState(offset.toFloat(), remainingVelocity)
                        .animateTo(0f, animationSpec()) {
                            updateOffset(offset.copyWith(value))
                        }
                    if (abs(offset.toFloat()) < 0.5f) updateOffset(offset.copyWith(0f))
                }
                springJob = bounceJob
                bounceJob.join()
                if (springJob === bounceJob) springJob = null
            }
        } finally {
            flingToScrollOffset = Offset.Zero
            if (offset != Offset.Zero && !userInputActive && springJob?.isActive != true) {
                val recoverJob = animationScope.launch {
                    val start = offset.toFloat()
                    if (start != 0f && start.isFinite()) {
                        AnimationState(start, 0f).animateTo(0f, animationSpec()) {
                            updateOffset(offset.copyWith(value))
                        }
                    }
                    updateOffset(offset.copyWith(0f))
                }
                springJob = recoverJob
            }
        }
    }

    private fun updateOffset(value: Offset) {
        if (offset == value) return
        offset = value
        invalidatePlacementCallback?.invoke()
    }

    /**
     * Reverse drag is consumed in visible pixels, not raw pixels. Raw offset has no upper
     * bound while the visible offset is saturated, so consuming raw would make the content
     * stay stuck at the edge until all accumulated drag is paid back.
     */
    private fun consumeOffsetByHand(delta: Offset): Offset {
        val old = offset.toFloat()
        val d = delta.toFloat()
        val distance = axisDistance()
        val fraction = MaxFraction
        if (old == 0f || d == 0f || d.sign == old.sign ||
            distance <= 0f || !distance.isFinite() || fraction <= 0f
        ) {
            return consumeOffset(delta)
        }
        val shown = computeOffset(old, distance)
        val next = shown + d
        if (next == 0f || next.sign != shown.sign) {
            updateOffset(offset.copyWith(0f))
            return (-shown).toOffset()
        }
        updateOffset(offset.copyWith(rawOffset(next, distance, fraction)))
        return d.toOffset()
    }

    private fun computeOffset(overscrollDistance: Float, maxDistance: Float): Float {
        val progress =
            (1f - exp(-abs(overscrollDistance / maxDistance * MaxFraction))) * overscrollDistance.sign
        return progress * maxDistance
    }

    private fun rawOffset(shown: Float, distance: Float, fraction: Float): Float =
        -distance / fraction * ln(1f - (abs(shown) / distance).coerceAtMost(0.999f)) * shown.sign

    private fun consumeOffset(delta: Offset): Offset {
        val oldOffset = offset.toFloat()
        val d = delta.toFloat()
        val consumed =
            if (oldOffset == 0f || (oldOffset + d).sign == oldOffset.sign) {
                d
            } else {
                -oldOffset
            }
        updateOffset(offset.copyWith(oldOffset + consumed))
        return consumed.toOffset()
    }

    private fun axisDistance(): Float = when (axis) {
        Axis.Horizontal -> viewport.width
        Axis.Vertical -> viewport.height
        Axis.None -> 0f
    }

    private fun animationSpec(): AnimationSpec<Float> =
        spring(dampingRatio = 1f, stiffness = 150f, visibilityThreshold = 0.5f)

    private fun Offset.toFloat(): Float = when (axis) {
        Axis.Vertical -> y
        Axis.Horizontal -> x
        Axis.None -> 0f
    }

    private fun Velocity.toFloat(): Float = when (axis) {
        Axis.Vertical -> y
        Axis.Horizontal -> x
        Axis.None -> 0f
    }

    private fun Float.toOffset(): Offset = when (axis) {
        Axis.Vertical -> Offset(0f, this)
        Axis.Horizontal -> Offset(this, 0f)
        Axis.None -> Offset.Zero
    }

    private fun Offset.copyWith(value: Float): Offset = when (axis) {
        Axis.Vertical -> copy(y = value)
        Axis.Horizontal -> copy(x = value)
        Axis.None -> this
    }

    private fun Velocity.copyWith(value: Float): Velocity = when (axis) {
        Axis.Vertical -> copy(y = value)
        Axis.Horizontal -> copy(x = value)
        Axis.None -> this
    }

    private enum class Axis {
        None,
        Vertical,
        Horizontal,
    }

    private companion object {
        const val ScrollResidue = 0.01f
        const val MaxFraction = 0.65f
        const val FrameTimeNanos = 1_000_000_000L / 120L
    }
}
