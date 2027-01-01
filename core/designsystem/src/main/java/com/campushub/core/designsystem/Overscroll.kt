package com.campushub.core.designsystem

// 最小过度滚动实现：只做阻尼平移和回弹，不缩放整页。
// 思路与部分物理参数参考 NeriPlayer 的 AdvancedGlassOverscroll（GPL-3.0），
// 去掉了玻璃/背景同步，避免把整套视觉系统搬进来。
// https://github.com/cwuom/NeriPlayer

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CampusOverscrollHost(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val factory = remember(density.density) {
        CampusOverscrollFactory(with(density) { OVERSCROLL_RESISTANCE_SCALE_DP.dp.toPx() })
    }
    CompositionLocalProvider(LocalOverscrollFactory provides factory, content = content)
}

private class CampusOverscrollFactory(
    private val resistanceScalePx: Float,
) : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect =
        CampusOverscrollEffect(resistanceScalePx)

    override fun equals(other: Any?): Boolean =
        other is CampusOverscrollFactory && other.resistanceScalePx == resistanceScalePx

    override fun hashCode(): Int = resistanceScalePx.hashCode()
}

private class CampusOverscrollEffect(
    private val resistanceScalePx: Float,
) : OverscrollEffect {
    private var offsetY = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidatePlacement?.invoke()
            }
        }
    private var rawDragY = 0f
    private var animationJob: Job? = null
    private var invalidatePlacement: (() -> Unit)? = null
    private var launchAnimation: ((suspend CoroutineScope.() -> Unit) -> Job)? = null

    override val isInProgress: Boolean
        get() = abs(offsetY) > OFFSET_THRESHOLD_PX

    override val node: DelegatableNode = CampusOverscrollNode(this)

    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset {
        if (source != NestedScrollSource.UserInput) return performScroll(delta)

        animationJob?.cancel()

        var scrollDeltaY = delta.y
        var overscrollConsumedY = 0f
        if (
            abs(offsetY) > OFFSET_THRESHOLD_PX &&
            delta.y != 0f &&
            sign(delta.y) != sign(offsetY)
        ) {
            val consumed = if (abs(offsetY) <= abs(delta.y)) -offsetY else delta.y
            if (abs(offsetY) <= abs(delta.y)) {
                resetOffset()
            } else {
                offsetY += consumed
                rawDragY = restoredDrag(offsetY)
            }
            scrollDeltaY -= consumed
            overscrollConsumedY = consumed
        }

        val adjustedDelta = Offset(delta.x, scrollDeltaY)
        val scrollConsumed = performScroll(adjustedDelta)
        val unconsumedY = adjustedDelta.y - scrollConsumed.y
        val overscrollDeltaY = if (abs(unconsumedY) > MIN_OVERSCROLL_DELTA_PX) {
            applyDrag(unconsumedY)
            unconsumedY
        } else {
            0f
        }

        return Offset(
            x = scrollConsumed.x,
            y = overscrollConsumedY + scrollConsumed.y + overscrollDeltaY,
        )
    }

    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity,
    ) {
        animationJob?.cancel()

        var flingVelocity = velocity
        val hadActiveOverscroll = abs(offsetY) > OFFSET_THRESHOLD_PX && velocity.y != 0f
        if (hadActiveOverscroll && sign(velocity.y) != sign(offsetY)) {
            handOffReverseFling(velocity, performFling)
            return
        }
        if (hadActiveOverscroll) {
            startReturnAnimation(velocity.y)
            flingVelocity = Velocity(velocity.x, 0f)
        }

        val consumed = performFling(flingVelocity)
        val remaining = flingVelocity - consumed
        if (!hadActiveOverscroll) {
            startReturnAnimation(remaining.y / POST_FLING_ATTENUATION)
        }
    }

    private suspend fun handOffReverseFling(
        incoming: Velocity,
        performFling: suspend (Velocity) -> Velocity,
    ) = coroutineScope {
        val release = async<Unit>(start = CoroutineStart.LAZY) {
            var remainingVelocityY = 0f
            withContext(ReverseFlingPhysicsDurationScale) {
                val direction = sign(offsetY)
                AnimationState(
                    initialValue = offsetY,
                    initialVelocity = incoming.y.coerceIn(
                        -resistanceScalePx * MAX_INITIAL_VELOCITY_SCALE_MULTIPLIER,
                        resistanceScalePx * MAX_INITIAL_VELOCITY_SCALE_MULTIPLIER,
                    ),
                ).animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = CRITICAL_DAMPING_RATIO,
                        stiffness = springStiffness(returnPeriodSeconds(offsetY)),
                        visibilityThreshold = OFFSET_THRESHOLD_PX,
                    ),
                ) {
                    val crossedOrigin = isRunning && value * direction <= 0f
                    val maxOffset = maxOffset()
                    offsetY = if (direction > 0f) {
                        value.coerceIn(0f, maxOffset)
                    } else {
                        value.coerceIn(-maxOffset, 0f)
                    }
                    rawDragY = restoredDrag(offsetY)
                    if (crossedOrigin) {
                        remainingVelocityY = if (this.velocity * incoming.y > 0f) this.velocity else 0f
                        cancelAnimation()
                    }
                }
            }
            ensureActive()
            resetOffset()
            performFling(Velocity(incoming.x, remainingVelocityY))
        }
        animationJob = release
        try {
            release.start()
            release.await()
        } finally {
            if (animationJob === release) animationJob = null
        }
    }

    fun attach(
        invalidatePlacement: () -> Unit,
        launchAnimation: (suspend CoroutineScope.() -> Unit) -> Job,
    ) {
        this.invalidatePlacement = invalidatePlacement
        this.launchAnimation = launchAnimation
    }

    fun currentOffsetY(): Float = offsetY

    fun detach() {
        animationJob?.cancel()
        animationJob = null
        resetOffset()
        invalidatePlacement = null
        launchAnimation = null
    }

    private fun applyDrag(delta: Float) {
        rawDragY = (rawDragY + delta).coerceIn(-maxRawDrag(), maxRawDrag())
        offsetY = dampedOffset(rawDragY)
    }

    private fun startReturnAnimation(initialVelocity: Float = 0f) {
        if (abs(offsetY) <= OFFSET_THRESHOLD_PX && initialVelocity == 0f) {
            resetOffset()
            return
        }
        val launch = launchAnimation ?: return
        animationJob?.cancel()
        val returnDirection = sign(if (offsetY != 0f) offsetY else initialVelocity)
        animationJob = launch {
            animate(
                initialValue = offsetY,
                targetValue = 0f,
                initialVelocity = initialVelocity.coerceIn(
                    -resistanceScalePx * MAX_INITIAL_VELOCITY_SCALE_MULTIPLIER,
                    resistanceScalePx * MAX_INITIAL_VELOCITY_SCALE_MULTIPLIER,
                ),
                animationSpec = spring(
                    dampingRatio = CRITICAL_DAMPING_RATIO,
                    stiffness = springStiffness(returnPeriodSeconds(offsetY)),
                    visibilityThreshold = OFFSET_THRESHOLD_PX,
                ),
            ) { value, _ ->
                val maxOffset = maxOffset()
                offsetY = if (returnDirection > 0f) {
                    value.coerceIn(0f, maxOffset)
                } else {
                    value.coerceIn(-maxOffset, 0f)
                }
                rawDragY = restoredDrag(offsetY)
            }
            resetOffset()
        }
    }

    private fun resetOffset() {
        offsetY = 0f
        rawDragY = 0f
    }

    private fun dampedOffset(raw: Float): Float {
        if (raw == 0f || resistanceScalePx <= 0f) return 0f
        val normalized = abs(raw) / resistanceScalePx
        val maxOffset = maxOffset()
        return sign(raw) * maxOffset * (1f - exp(-normalized))
    }

    private fun restoredDrag(offset: Float): Float {
        if (offset == 0f || resistanceScalePx <= 0f) return 0f
        val maxOffset = maxOffset()
        val normalized = (abs(offset) / maxOffset).coerceIn(0f, 1f - INVERSE_EPSILON)
        return sign(offset) * -resistanceScalePx * ln(1f - normalized)
    }

    private fun maxOffset(): Float =
        (resistanceScalePx * MAX_OVERSCROLL_OFFSET_RATIO).coerceAtLeast(0f)

    private fun maxRawDrag(): Float =
        if (resistanceScalePx <= 0f) 0f else resistanceScalePx * -ln(INVERSE_EPSILON)

    private fun returnPeriodSeconds(offset: Float): Float {
        if (resistanceScalePx <= 0f) return MIN_RETURN_SPRING_PERIOD_SECONDS
        val progress = (abs(offset) / maxOffset()).coerceIn(0f, 1f)
        return MIN_RETURN_SPRING_PERIOD_SECONDS +
            (MAX_RETURN_SPRING_PERIOD_SECONDS - MIN_RETURN_SPRING_PERIOD_SECONDS) * progress
    }

    private fun springStiffness(periodSeconds: Float): Float =
        ((2.0 * PI) / periodSeconds).pow(2.0).toFloat()
}

private class CampusOverscrollNode(
    private val effect: CampusOverscrollEffect,
) : Modifier.Node(), LayoutModifierNode {
    override fun onAttach() {
        super.onAttach()
        effect.attach(
            invalidatePlacement = { invalidatePlacement() },
            launchAnimation = { block -> coroutineScope.launch(block = block) },
        )
    }

    override fun onDetach() {
        effect.detach()
        super.onDetach()
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val offsetY = effect.currentOffsetY()
            if (offsetY == 0f) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    translationY = round(offsetY).toFloat()
                }
            }
        }
    }
}

private object ReverseFlingPhysicsDurationScale : MotionDurationScale {
    override val scaleFactor: Float = 1f
}

private const val OVERSCROLL_RESISTANCE_SCALE_DP = 108f
private const val OFFSET_THRESHOLD_PX = 1f
private const val MIN_OVERSCROLL_DELTA_PX = 0.5f
private const val CRITICAL_DAMPING_RATIO = 1f
private const val MIN_RETURN_SPRING_PERIOD_SECONDS = 0.44f
private const val MAX_RETURN_SPRING_PERIOD_SECONDS = 0.62f
private const val MAX_INITIAL_VELOCITY_SCALE_MULTIPLIER = 18f
private const val POST_FLING_ATTENUATION = 1.53333f
private const val MAX_OVERSCROLL_OFFSET_RATIO = 0.66f
private const val INVERSE_EPSILON = 0.0001f
