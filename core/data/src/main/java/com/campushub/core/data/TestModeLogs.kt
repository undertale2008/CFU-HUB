package com.campushub.core.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 测试模式日志的落盘约定与导出工具。
 * 日志保存在 app 私有目录 files/test-mode-logs，导出时才复制到公共 Download/CFU-HUB-logs。
 */
object TestModeLogs {
    const val DIR_NAME = "test-mode-logs"
    const val CURRENT_FILE_NAME = "test-mode.log"
    const val MAX_FILE_BYTES = 512L * 1024L
    const val MAX_ROTATED_FILES = 3

    fun dir(context: Context): File = File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    fun currentFile(context: Context): File = File(dir(context), CURRENT_FILE_NAME)

    fun rotatedFile(context: Context, index: Int): File = File(dir(context), "test-mode.$index.log")

    /** 由旧到新：test-mode.3.log、test-mode.2.log、test-mode.1.log、test-mode.log */
    fun existingFiles(context: Context): List<File> {
        val files = ArrayList<File>()
        for (index in MAX_ROTATED_FILES downTo 1) {
            val file = rotatedFile(context, index)
            if (file.isFile && file.length() > 0L) files.add(file)
        }
        val current = currentFile(context)
        if (current.isFile && current.length() > 0L) files.add(current)
        return files
    }

    fun totalBytes(context: Context): Long {
        val directory = File(context.filesDir, DIR_NAME)
        if (!directory.isDirectory) return 0L
        return directory.listFiles()
            ?.filter { it.isFile && it.name.startsWith("test-mode") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    fun formatSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    /** 把现有日志合并成一个文件导出到公共 Download/CFU-HUB-logs，返回可读路径。 */
    fun export(context: Context): Result<String> = runCatching {
        val files = existingFiles(context)
        if (files.isEmpty()) error("暂无日志，请先开启测试模式")
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val displayName = "CFU-HUB-test-$stamp.txt"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportWithMediaStore(context, displayName, files)
        } else {
            exportToLegacyDownloads(context, displayName, files)
        }
    }

    private fun exportWithMediaStore(context: Context, displayName: String, files: List<File>): String {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CFU-HUB-logs")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("无法创建导出文件")
        try {
            val output = resolver.openOutputStream(uri) ?: error("无法写入导出文件")
            output.use { writeCombined(context, it, files) }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        return "Download/CFU-HUB-logs/$displayName"
    }

    @Suppress("DEPRECATION")
    private fun exportToLegacyDownloads(context: Context, displayName: String, files: List<File>): String {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "CFU-HUB-logs",
        )
        if (!dir.exists() && !dir.mkdirs()) error("无法创建导出目录")
        val target = File(dir, displayName)
        target.outputStream().use { writeCombined(context, it, files) }
        return target.absolutePath
    }

    private fun writeCombined(context: Context, output: OutputStream, files: List<File>) {
        output.write("# CFU-HUB 测试模式日志\n".toByteArray(Charsets.UTF_8))
        output.write("# 应用: ${context.packageName}\n".toByteArray(Charsets.UTF_8))
        output.write(
            "# 导出时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}\n"
                .toByteArray(Charsets.UTF_8),
        )
        files.forEach { file ->
            output.write("\n===== ${file.name} · ${file.length()} bytes =====\n".toByteArray(Charsets.UTF_8))
            file.inputStream().use { it.copyTo(output) }
        }
        output.write("\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }
}
