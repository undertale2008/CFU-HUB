package com.campushub.core.designsystem

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

@OptIn(ExperimentalSharedTransitionApi::class)
private val LocalCampusSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
private val LocalCampusAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** 共享元素 key 的集中约定，来源卡片和目标页面必须使用同一个 key。 */
object CampusSharedKeys {
    fun service(serviceId: String): String = "service:$serviceId"
    fun route(route: String): String = "route:$route"
    fun chaoxingCourse(courseId: String, classId: String): String =
        "chaoxing:course:$courseId:$classId"
}

/**
 * 给来源卡片/目标页面容器加共享边界。
 * 没有共享过渡环境时原样返回，普通页面不受影响。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.campusSharedBounds(key: String?): Modifier {
    if (key == null) return this
    val sharedScope = LocalCampusSharedTransitionScope.current ?: return this
    val animatedScope = LocalCampusAnimatedVisibilityScope.current ?: return this
    val base = this
    return with(sharedScope) {
        base.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = animatedScope,
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
        )
    }
}

/**
 * 为当前目的地提供共享元素作用域。
 * targetKey 非空时，用整个页面作为容器变换的目标；为空时只给来源卡片提供作用域。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun CampusSharedElementHost(
    sharedScope: SharedTransitionScope,
    animatedScope: AnimatedVisibilityScope,
    targetKey: String? = null,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalCampusSharedTransitionScope provides sharedScope,
        LocalCampusAnimatedVisibilityScope provides animatedScope,
    ) {
        if (targetKey != null) {
            Box(modifier = Modifier.fillMaxSize().campusSharedBounds(targetKey)) {
                content()
            }
        } else {
            content()
        }
    }
}

/**
 * 内部二级页面切换（如学习通课程列表 → 课程详情）改用当前 AnimatedContentScope 的共享元素作用域。
 * SharedTransitionScope 仍由外层 CampusSharedElementHost 提供。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun CampusSharedAnimatedVisibilityScope(
    animatedScope: AnimatedVisibilityScope,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalCampusAnimatedVisibilityScope provides animatedScope,
        content = content,
    )
}
