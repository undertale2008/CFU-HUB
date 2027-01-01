package com.campushub.app

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 测试模式的主线程卡顿看门狗：每 100ms 向主线程投递一个探针，超过 150ms 没有执行
 * 就打印主线程当前堆栈，用来定位“帧时间分项都正常、却卡了 300ms”的阻塞代码。
 * 只在测试模式且 Activity 前台时运行。
 */
object MainThreadBlockLogger {
    private const val TAG = "CFU-Block"
    private const val PROBE_INTERVAL_MS = 100L
    private const val BLOCK_THRESHOLD_MS = 150L
    private const val MAX_STACK_FRAMES = 18

    private val active = AtomicBoolean(false)
    private var thread: Thread? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun start() {
        if (!active.compareAndSet(false, true)) return
        Log.i(TAG, "[start] threshold=${BLOCK_THRESHOLD_MS}ms screen=${FrameMetricsLogger.screen}")
        thread = Thread({ loop() }, "cfu-main-block").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        if (!active.getAndSet(false)) return
        thread?.interrupt()
        thread = null
        Log.i(TAG, "[stop]")
    }

    private fun loop() {
        while (active.get()) {
            val latch = CountDownLatch(1)
            mainHandler.post { latch.countDown() }
            val responded = try {
                latch.await(BLOCK_THRESHOLD_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                break
            }
            if (!responded) {
                val stack = Looper.getMainLooper().thread.stackTrace
                Log.w(
                    TAG,
                    "[blocked>${BLOCK_THRESHOLD_MS}ms] screen=${FrameMetricsLogger.screen}",
                )
                stack.take(MAX_STACK_FRAMES).forEach { frame ->
                    Log.w(TAG, "  at $frame")
                }
            }
            try {
                Thread.sleep(PROBE_INTERVAL_MS)
            } catch (_: InterruptedException) {
                break
            }
        }
    }
}
