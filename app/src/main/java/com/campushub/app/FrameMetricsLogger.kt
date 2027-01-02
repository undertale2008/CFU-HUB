package com.campushub.app

import android.app.Activity
import android.app.ActivityManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 测试模式下的帧时间采集：把每个 jank 帧的 CPU/GPU/布局耗时分项，以及每 2 秒的
 * 平均 FPS、p95、最大帧耗时写入 logcat，由 TestModeLogRecorder 一并导出。
 *
 * 只在测试模式且 Activity 前台时注册，FrameMetrics 回调放到独立线程，避免采集本身
 * 拖慢主线程。字段含义参考 Android 官方 FrameMetrics。
 */
object FrameMetricsLogger {
    private const val TAG = "CFU-Frames"
    private const val SUMMARY_WINDOW_NS = 2_000_000_000L
    private const val JANK_MULTIPLIER = 1.5
    private const val JANK_LOG_MULTIPLIER = 3.0

    private val active = AtomicBoolean(false)
    private var window: Window? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var listener: Window.OnFrameMetricsAvailableListener? = null
    private var frameIntervalNs: Long = 8_333_333L
    private var windowStartNs: Long = 0L
    private var frameCount: Int = 0
    private var jankCount: Int = 0
    private var totalSumNs: Long = 0L
    private var maxTotalNs: Long = 0L
    private var lastIntendedVsync: Long = Long.MIN_VALUE
    private val totals = ArrayList<Long>(256)

    @Volatile
    private var currentScreen: String = "startup"

    val screen: String
        get() = currentScreen

    fun setScreen(route: String?) {
        val label = route ?: "startup"
        if (label == currentScreen) return
        currentScreen = label
        if (active.get()) Log.i(TAG, "[screen] $label")
    }

    @Synchronized
    fun start(activity: Activity) {
        if (active.get()) return
        val refreshRate = refreshRate(activity)
        val preferredRate = activity.window.attributes.preferredRefreshRate
        val intervalNs = (1_000_000_000.0 / refreshRate).toLong().coerceAtLeast(1L)
        val newThread = HandlerThread("cfu-frame-metrics").apply { start() }
        val newHandler = Handler(newThread.looper)
        val newListener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
            process(metrics, dropped)
        }
        window = activity.window
        thread = newThread
        handler = newHandler
        listener = newListener
        frameIntervalNs = intervalNs
        lastIntendedVsync = Long.MIN_VALUE
        resetWindow(0L)
        active.set(true)
        activity.window.addOnFrameMetricsAvailableListener(newListener, newHandler)

        val animatorScale = runCatching {
            Settings.Global.getFloat(
                activity.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        val powerSave = runCatching {
            activity.getSystemService(PowerManager::class.java)?.isPowerSaveMode ?: false
        }.getOrDefault(false)
        val lowRam = runCatching {
            activity.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: false
        }.getOrDefault(false)
        Log.i(
            TAG,
            String.format(
                Locale.US,
                "[start] version=%s(%d) sdk=%d device=%s refresh=%.2fHz preferred=%.2fHz interval=%.2fms screen=%s animatorScale=%.2f powerSave=%s lowRam=%s",
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE,
                Build.VERSION.SDK_INT,
                Build.MODEL,
                refreshRate,
                preferredRate,
                intervalNs / 1_000_000.0,
                currentScreen,
                animatorScale,
                powerSave,
                lowRam,
            ),
        )
    }

    @Synchronized
    fun stop() {
        if (!active.getAndSet(false)) return
        val oldWindow = window
        val oldListener = listener
        if (oldWindow != null && oldListener != null) {
            runCatching { oldWindow.removeOnFrameMetricsAvailableListener(oldListener) }
        }
        listener = null
        window = null
        handler?.removeCallbacksAndMessages(null)
        handler = null
        thread?.quitSafely()
        thread = null
        Log.i(TAG, "[stop]")
    }

    private fun process(metrics: FrameMetrics, listenerDropCount: Int) {
        val nowNs = SystemClock.elapsedRealtimeNanos()
        val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        val intendedVsync = metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
        if (intendedVsync != 0L) {
            if (intendedVsync == lastIntendedVsync) return
            lastIntendedVsync = intendedVsync
        }
        if (windowStartNs == 0L) windowStartNs = nowNs

        frameCount++
        totalSumNs += total
        maxTotalNs = maxOf(maxTotalNs, total)
        totals.add(total)

        val jankThresholdNs = (frameIntervalNs * JANK_MULTIPLIER).toLong()
        if (total > jankThresholdNs) {
            jankCount++
            if (total > (frameIntervalNs * JANK_LOG_MULTIPLIER).toLong()) {
                logJank(metrics, total, listenerDropCount)
            }
        }

        val elapsedNs = nowNs - windowStartNs
        if (elapsedNs >= SUMMARY_WINDOW_NS) {
            val fps = frameCount * 1_000_000_000.0 / elapsedNs
            val sorted = totals.sorted()
            val p95 = sorted[((sorted.size - 1) * 0.95).toInt()]
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "[fps] screen=%s window=%.0fms frames=%d fps=%.1f avg=%.1fms p95=%.1fms max=%.1fms jank=%d",
                    currentScreen,
                    elapsedNs / 1_000_000.0,
                    frameCount,
                    fps,
                    totalSumNs / 1_000_000.0 / frameCount,
                    p95 / 1_000_000.0,
                    maxTotalNs / 1_000_000.0,
                    jankCount,
                ),
            )
            resetWindow(nowNs)
        }
    }

    private fun logJank(metrics: FrameMetrics, total: Long, listenerDropCount: Int) {
        val input = metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION)
        val animation = metrics.getMetric(FrameMetrics.ANIMATION_DURATION)
        val layout = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION)
        val draw = metrics.getMetric(FrameMetrics.DRAW_DURATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sync = metrics.getMetric(FrameMetrics.SYNC_DURATION)
            val gpu = metrics.getMetric(FrameMetrics.GPU_DURATION)
            val swap = metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)
            val command = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "[jank] screen=%s total=%.1fms input=%.1f anim=%.1f layout=%.1f draw=%.1f sync=%.1f gpu=%.1f swap=%.1f cmd=%.1f listenerDrops=%d",
                    currentScreen,
                    total / 1_000_000.0,
                    input / 1_000_000.0,
                    animation / 1_000_000.0,
                    layout / 1_000_000.0,
                    draw / 1_000_000.0,
                    sync / 1_000_000.0,
                    gpu / 1_000_000.0,
                    swap / 1_000_000.0,
                    command / 1_000_000.0,
                    listenerDropCount,
                ),
            )
        } else {
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "[jank] screen=%s total=%.1fms input=%.1f anim=%.1f layout=%.1f draw=%.1f listenerDrops=%d",
                    currentScreen,
                    total / 1_000_000.0,
                    input / 1_000_000.0,
                    animation / 1_000_000.0,
                    layout / 1_000_000.0,
                    draw / 1_000_000.0,
                    listenerDropCount,
                ),
            )
        }
    }

    private fun resetWindow(startNs: Long) {
        windowStartNs = startNs
        frameCount = 0
        jankCount = 0
        totalSumNs = 0L
        maxTotalNs = 0L
        totals.clear()
    }

    private fun refreshRate(activity: Activity): Float {
        val rate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display?.refreshRate
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay.refreshRate
        }
        return rate?.takeIf { it > 0f } ?: 60f
    }
}
