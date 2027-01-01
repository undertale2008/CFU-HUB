package com.campushub.core.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween

/**
 * 全局动效 token。页面不要自己写时长/曲线。
 *
 * 主 tab 切换参考 NeriPlayer 的 MainTabLayerHost / AdvancedGlassNavigationTransition：
 * 手机只做整页水平平移；最小宽度 >= 600dp 的宽屏才叠加 0.94→1 缩放与透明度。
 * 400ms，使用 Material 标准缓动 (0.4, 0, 0.2, 1)。
 * 页面进出等其他场景优先使用 MaterialTheme.motionScheme 的官方 spec。
 */
object CampusMotion {
    const val TabTransitionDurationMs = 400
    const val DetailEnterDurationMs = 220
    const val DetailExitDurationMs = 240
    const val WideTabScale = 0.94f
    val StandardEasing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

    fun <T> tabSpec(): TweenSpec<T> = tween(
        durationMillis = TabTransitionDurationMs,
        easing = StandardEasing,
    )

    /** 二级页进出参考 NeriPlayer 的 MAIN_TAB_DETAIL_OPEN/CLOSE_DURATION_MS。 */
    fun <T> detailEnterSpec(): TweenSpec<T> = tween(
        durationMillis = DetailEnterDurationMs,
        easing = StandardEasing,
    )

    fun <T> detailExitSpec(): TweenSpec<T> = tween(
        durationMillis = DetailExitDurationMs,
        easing = StandardEasing,
    )
}
