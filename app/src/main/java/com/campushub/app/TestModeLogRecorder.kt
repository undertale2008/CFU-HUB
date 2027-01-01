package com.campushub.app

import android.content.Context
import android.util.Log
import com.campushub.core.data.TestModeLogs
import com.campushub.core.network.ProtocolLog
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 测试模式日志采集器（应用进程内单例）。
 *
 * 开启后：
 * 1. 起一个 logcat 子进程，只抓本应用进程（--pid）的日志，按行追加到私有日志文件；
 * 2. 注册全局未捕获异常处理器，崩溃栈兜底落盘后再交回系统默认处理；
 * 3. 监听 [ProtocolLog]，把协议调试日志一并落盘。
 *
 * 日志写入 files/test-mode-logs，按大小滚动（当前文件 512KB，保留 3 个历史文件）。
 */
object TestModeLogRecorder {
    private const val TAG = "TestModeLog"
    private const val LOGCAT_PATH = "/system/bin/logcat"

    private val running = AtomicBoolean(false)
    private val generation = AtomicLong(0L)

    @Volatile
    private var writer: RollingLogWriter? = null
    @Volatile
    private var logcatThread: Thread? = null
    @Volatile
    private var logcatProcess: Process? = null
    @Volatile
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    @Volatile
    private var sink: ((String) -> Unit)? = null

    fun start(context: Context) {
        if (!running.compareAndSet(false, true)) return
        val currentGeneration = generation.incrementAndGet()
        try {
            val appContext = context.applicationContext
            val newWriter = RollingLogWriter(appContext)
            writer = newWriter
            newWriter.append(
                "=== 测试模式开始 · ${now()} · pid=${android.os.Process.myPid()} · " +
                    "${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) ===",
            )
            installCrashHandler(newWriter)
            val newSink: (String) -> Unit = { line -> newWriter.append("[protocol] $line") }
            sink = newSink
            ProtocolLog.addSink(newSink)
            startLogcat(newWriter, currentGeneration)
        } catch (t: Throwable) {
            Log.w(TAG, "启动测试模式日志采集失败", t)
            running.set(false)
            sink?.let { ProtocolLog.removeSink(it) }
            sink = null
            restoreCrashHandler()
            writer?.let {
                it.append("=== 测试模式启动失败 · ${t.message ?: t.javaClass.simpleName} ===")
                it.close()
            }
            writer = null
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        generation.incrementAndGet()
        val process = logcatProcess
        logcatProcess = null
        runCatching { process?.destroy() }
        val thread = logcatThread
        logcatThread = null
        runCatching { thread?.interrupt() }
        sink?.let { ProtocolLog.removeSink(it) }
        sink = null
        restoreCrashHandler()
        val currentWriter = writer
        writer = null
        currentWriter?.let {
            it.append("=== 测试模式停止 · ${now()} ===")
            it.close()
        }
    }

    fun isRunning(): Boolean = running.get()

    private fun startLogcat(logWriter: RollingLogWriter, currentGeneration: Long) {
        val thread = Thread({
            while (running.get() && generation.get() == currentGeneration) {
                var process: Process? = null
                try {
                    process = ProcessBuilder(
                        LOGCAT_PATH,
                        "-v",
                        "threadtime",
                        "--pid=${android.os.Process.myPid()}",
                    )
                        .redirectErrorStream(true)
                        .start()
                    logcatProcess = process
                    process.inputStream.bufferedReader().use { reader ->
                        while (running.get() && generation.get() == currentGeneration) {
                            val line = reader.readLine() ?: break
                            logWriter.append(line)
                        }
                    }
                } catch (t: Throwable) {
                    if (running.get() && generation.get() == currentGeneration) {
                        logWriter.append("测试模式: logcat 读取失败: ${t.message ?: t.javaClass.simpleName}")
                    }
                } finally {
                    if (logcatProcess === process) logcatProcess = null
                    runCatching { process?.destroy() }
                }
                if (running.get() && generation.get() == currentGeneration) {
                    try {
                        Thread.sleep(1000L)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        }, "cfu-test-logcat")
        thread.isDaemon = true
        logcatThread = thread
        thread.start()
    }

    private fun installCrashHandler(logWriter: RollingLogWriter) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        previousHandler = previous
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                logWriter.append("!!! 未捕获异常 · thread=${thread.name} !!!")
                logWriter.append(throwable.stackTraceToString())
            }
            logWriter.close()
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    private fun restoreCrashHandler() {
        val previous = previousHandler
        previousHandler = null
        Thread.setDefaultUncaughtExceptionHandler(previous)
    }

    private fun now(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date())

    /** 简单的大小滚动写入器；所有写入串行化，避免 logcat 线程与协议日志并发写坏文件。 */
    private class RollingLogWriter(context: Context) {
        private val dir = TestModeLogs.dir(context)
        private val currentFile = TestModeLogs.currentFile(context)
        private val writeLock = Any()

        @Volatile
        private var closed = false
        private var stream: FileOutputStream? = null

        fun append(line: String) {
            synchronized(writeLock) {
                if (closed) return
                try {
                    val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
                    if (currentFile.isFile &&
                        currentFile.length() + bytes.size > TestModeLogs.MAX_FILE_BYTES
                    ) {
                        closeStreamLocked()
                        rotateLocked()
                    }
                    if (stream == null) {
                        if (!dir.exists()) dir.mkdirs()
                        stream = FileOutputStream(currentFile, true)
                    }
                    stream?.write(bytes)
                    stream?.flush()
                } catch (_: Throwable) {
                    // 日志写入失败不影响业务
                }
            }
        }

        fun close() {
            synchronized(writeLock) {
                if (closed) return
                closed = true
                closeStreamLocked()
            }
        }

        private fun closeStreamLocked() {
            runCatching { stream?.flush() }
            runCatching { stream?.close() }
            stream = null
        }

        private fun rotateLocked() {
            val max = TestModeLogs.MAX_ROTATED_FILES
            val oldest = File(dir, "test-mode.$max.log")
            if (oldest.exists()) oldest.delete()
            for (index in max - 1 downTo 1) {
                val source = File(dir, "test-mode.$index.log")
                if (source.exists()) source.renameTo(File(dir, "test-mode.${index + 1}.log"))
            }
            if (currentFile.exists()) currentFile.renameTo(File(dir, "test-mode.1.log"))
        }
    }
}
