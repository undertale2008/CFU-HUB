package com.campushub.app

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.campushub.feature.chaoxing.ChaoxingController
import com.campushub.service.chaoxing.protocol.ChaoxingClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.campushub.core.data.AppSettings
import com.campushub.core.data.DarkMode
import com.campushub.core.data.SettingsStore
import com.campushub.core.data.UiStyle
import com.campushub.core.designsystem.CampusHubTheme
import com.campushub.core.designsystem.CampusOverscrollHost
import com.campushub.core.designsystem.CampusVisualStyle
import org.koin.core.context.GlobalContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ChaoxingViewModel : ViewModel() {
    val controller = ChaoxingController(GlobalContext.get().get<ChaoxingClient>(), viewModelScope)
}

class MainActivity : ComponentActivity() {
    private val chaoxing by viewModels<ChaoxingViewModel>()
    private var returning = false

    override fun onStart() {
        super.onStart()
        // 冷启动由控制器恢复缓存后刷新；只对真正离开前台后的返回追加一轮同步。
        if (returning) chaoxing.controller.refreshOnOpen()
        returning = false
        // 应用回到前台时补拉测试模式常驻服务（后台启动前台服务可能受系统限制）
        val settingsStore = GlobalContext.get().get<SettingsStore>()
        lifecycleScope.launch {
            if (settingsStore.settings.first().testMode) {
                TestModeLogService.start(this@MainActivity)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyPreferredHighRefreshRate()
    }

    override fun onStop() {
        returning = !isChangingConfigurations
        super.onStop()
    }

    /**
     * 参考 NeriPlayer 的窗口刷新率策略：优先请求当前屏幕支持的最高刷新率。
     * 窗口偏好只是给系统的建议，最终仍可能受系统刷新率/省电策略影响。
     */
    private fun applyPreferredHighRefreshRate() {
        val display = window.decorView.display
            ?: (getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
                ?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return
        val maxRate = display.supportedModes.maxOfOrNull { it.refreshRate }
            ?.takeIf { it > 0f }
            ?: return
        val attributes = window.attributes
        if (attributes.preferredRefreshRate == maxRate &&
            attributes.preferredDisplayModeId == 0
        ) {
            return
        }
        attributes.preferredRefreshRate = maxRate
        attributes.preferredDisplayModeId = 0
        window.attributes = attributes
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val frameSettingsStore = GlobalContext.get().get<SettingsStore>()
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                frameSettingsStore.settings
                    .map { it.testMode }
                    .distinctUntilChanged()
                    .collectLatest { enabled ->
                        if (enabled) {
                            FrameMetricsLogger.start(this@MainActivity)
                            MainThreadBlockLogger.start()
                            try {
                                awaitCancellation()
                            } finally {
                                MainThreadBlockLogger.stop()
                                FrameMetricsLogger.stop()
                            }
                        } else {
                            MainThreadBlockLogger.stop()
                            FrameMetricsLogger.stop()
                        }
                    }
            }
        }
        setContent {
            val settingsStore = remember { GlobalContext.get().get<SettingsStore>() }
            val settings by settingsStore.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            val dark = when (settings.darkMode) {
                DarkMode.SYSTEM -> isSystemInDarkTheme()
                DarkMode.LIGHT -> false
                DarkMode.DARK -> true
            }
            // 深色模式下把状态栏/导航栏图标切为浅色，否则在深色背景上看不清
            val view = LocalView.current
            SideEffect {
                val window = (view.context as? Activity)?.window ?: return@SideEffect
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
            val visualStyle = when (settings.uiStyle) {
                UiStyle.GLASS -> CampusVisualStyle.GLASS
                UiStyle.CLASSIC -> CampusVisualStyle.CLASSIC
            }
            CampusHubTheme(seedColor = Color(settings.themeColorArgb), darkTheme = dark, style = visualStyle) {
                CampusOverscrollHost {
                    CampusHubRoot(chaoxing.controller)
                }
            }
        }
    }
}
