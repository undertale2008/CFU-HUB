package com.campushub.feature.chaoxing

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** 一次性主动定位的结果（WGS-84 原始坐标 + 精度/来源/时间/反查地址） */
data class EveningFix(
    /** 原始 WGS-84 纬度（Android LocationManager 返回值） */
    val latitude: Double,
    /** 原始 WGS-84 经度 */
    val longitude: Double,
    /** 水平精度（米）；<= 0 表示系统未给出 */
    val accuracyMeters: Float,
    /** 定位来源：network / gps / passive 等 */
    val provider: String,
    /** 定位时间（毫秒时间戳，Location.time） */
    val timeMillis: Long,
    /** true 表示没有拿到新鲜 fix，回退到了较新的缓存定位 */
    val isCached: Boolean,
    val address: String,
)

sealed interface LocationFetchResult {
    data class Success(val fix: EveningFix) : LocationFetchResult
    data class Failure(val message: String) : LocationFetchResult
}

private const val FRESH_TIMEOUT_MS = 12_000L
private const val GRACE_AFTER_FIRST_MS = 2_000L
private const val FRESH_AGE_MS = 60_000L
private const val CACHE_MAX_AGE_MS = 10 * 60 * 1000L
private const val OFFICIAL_CHAOXING_PACKAGE = "com.chaoxing.mobile"
private const val OFFICIAL_XGXT_URL = "https://xgxt.cfu.edu.cn/mobile/"

data class ProviderFix(val provider: String, val location: Location)

fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
}

/**
 * 主动获取一次「新鲜」定位（不伪造、不使用模拟位置）：
 * - Android 10+ 用 LocationManager.getCurrentLocation(provider, …)，旧版本用 requestSingleUpdate；
 * - 同时请求 NETWORK（室内/Wi-Fi 更稳）与 GPS，等待首个 fix 后再等最多 2 秒挑精度最好的；
 * - 12 秒超时；失败时仅回退到 10 分钟内较新的 lastKnown（并标记 isCached）；
 * - 权限不足 / 定位开关关闭 / 无可用 provider / 超时都返回明确文案，不抛异常。
 *
 * 注意：返回的经纬度保持系统原始的 WGS-84，坐标系对齐在展示与判定时用 ChaoxingGeo 完成。
 */
suspend fun fetchFreshLocation(
    context: Context,
    timeoutMs: Long = FRESH_TIMEOUT_MS,
): LocationFetchResult = withContext(Dispatchers.IO) {
    fetchFreshLocationBlocking(context, timeoutMs)
}

private suspend fun fetchFreshLocationBlocking(
    context: Context,
    timeoutMs: Long,
): LocationFetchResult {
    val appContext = context.applicationContext
    if (!hasLocationPermission(appContext)) {
        return LocationFetchResult.Failure("未授予定位权限，无法校验是否在查寝范围内")
    }
    val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        ?: return LocationFetchResult.Failure("系统定位服务不可用，请重启手机后重试")
    if (!isLocationEnabled(manager)) {
        return LocationFetchResult.Failure("系统定位已关闭，请开启「位置信息」（建议高精度/Wi-Fi 扫描模式）后重试")
    }
    val fineGranted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val available = runCatching { manager.allProviders }.getOrDefault(emptyList())
    val providers = buildList {
        if (LocationManager.NETWORK_PROVIDER in available) add(LocationManager.NETWORK_PROVIDER)
        if (fineGranted && LocationManager.GPS_PROVIDER in available) add(LocationManager.GPS_PROVIDER)
    }
    if (providers.isEmpty()) {
        return LocationFetchResult.Failure("设备没有可用的定位提供者（网络定位/GPS 均不可用）")
    }

    val callbackFixes = requestFreshFixes(appContext, manager, providers, timeoutMs)
    val now = System.currentTimeMillis()

    fun isFresh(location: Location): Boolean {
        val age = now - location.time
        return age in 0..FRESH_AGE_MS
    }

    fun isValid(location: Location): Boolean {
        val lat = location.latitude
        val lng = location.longitude
        if (!lat.isFinite() || !lng.isFinite()) return false
        if (lat < -90.0 || lat > 90.0 || lng < -180.0 || lng > 180.0) return false
        return !(lat == 0.0 && lng == 0.0)
    }

    fun accuracyScore(location: Location): Float = location.accuracy.takeIf { it > 0f } ?: 9999f

    val freshBest = callbackFixes
        .filter { isFresh(it.location) }
        .minWithOrNull(compareBy<ProviderFix>({ accuracyScore(it.location) }, { -it.location.time }))

    var chosen: ProviderFix? = freshBest
    var cached = freshBest == null

    if (chosen == null) {
        val cachedCandidates = buildList {
            addAll(callbackFixes.filter { !isFresh(it.location) })
            providers.forEach { provider ->
                val last = runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
                if (last != null) add(ProviderFix(provider, last))
            }
        }.filter { isValid(it.location) && now - it.location.time in 0..CACHE_MAX_AGE_MS }
        // 回退缓存：优先较新的，其次精度更好的
        chosen = cachedCandidates.maxWithOrNull(
            compareBy<ProviderFix>({ it.location.time }, { -accuracyScore(it.location) }),
        )
        cached = true
    }

    val fix = chosen
    if (fix != null) {
        val address = reverseGeocode(appContext, fix.location.latitude, fix.location.longitude)
        return LocationFetchResult.Success(
            EveningFix(
                latitude = fix.location.latitude,
                longitude = fix.location.longitude,
                accuracyMeters = fix.location.accuracy,
                provider = fix.provider,
                timeMillis = fix.location.time,
                isCached = cached,
                address = address,
            ),
        )
    }
    return LocationFetchResult.Failure(
        "未能获取最新定位（等待 ${timeoutMs / 1000} 秒超时），请到窗边、开启 GPS 与 Wi-Fi 后重试",
    )
}

private fun isFreshFix(location: Location): Boolean =
    System.currentTimeMillis() - location.time in 0..FRESH_AGE_MS

private fun isLocationEnabled(manager: LocationManager): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        runCatching { manager.isLocationEnabled }.getOrDefault(true)
    } else {
        runCatching {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(true)
    }
}

@SuppressLint("MissingPermission")
private suspend fun requestFreshFixes(
    context: Context,
    manager: LocationManager,
    providers: List<String>,
    timeoutMs: Long,
): List<ProviderFix> = coroutineScope {
    val channel = Channel<ProviderFix>(Channel.UNLIMITED)
    val signals = mutableListOf<CancellationSignal>()
    val listeners = mutableListOf<Pair<String, LocationListener>>()
    val executor = ContextCompat.getMainExecutor(context)
    try {
        providers.forEach { provider ->
            val deliver: (Location?) -> Unit = { loc ->
                if (loc != null) channel.trySend(ProviderFix(provider, loc))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val signal = CancellationSignal()
                signals += signal
                runCatching {
                    manager.getCurrentLocation(provider, signal, executor) { loc -> deliver(loc) }
                }
            } else {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        deliver(location)
                    }

                    override fun onProviderEnabled(provider: String) = Unit

                    override fun onProviderDisabled(provider: String) = Unit

                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                }
                listeners += provider to listener
                @Suppress("DEPRECATION")
                runCatching {
                    manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                }
            }
        }
        val collected = mutableListOf<ProviderFix>()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        var firstFreshAt = 0L
        while (true) {
            val nowElapsed = SystemClock.elapsedRealtime()
            val hasFresh = collected.any { isFreshFix(it.location) }
            // 只有拿到新鲜 fix 后才开始 2 秒宽限（等另一 provider 给出更准的结果）；
            // 若只有缓存位置，则继续等到总超时，避免过早回退到旧位置。
            val waitUntil = if (hasFresh) minOf(deadline, firstFreshAt + GRACE_AFTER_FIRST_MS) else deadline
            val wait = waitUntil - nowElapsed
            if (wait <= 0L) break
            val fix = withTimeoutOrNull(wait) { channel.receive() } ?: break
            val loc = fix.location
            if (!loc.latitude.isFinite() || !loc.longitude.isFinite()) continue
            if (loc.latitude == 0.0 && loc.longitude == 0.0) continue
            collected += fix
            if (isFreshFix(loc)) {
                if (firstFreshAt == 0L) firstFreshAt = SystemClock.elapsedRealtime()
                if (loc.accuracy in 0.1f..20f) break
                val freshProviders = collected
                    .filter { isFreshFix(it.location) }
                    .map { it.provider }
                    .distinct()
                    .size
                if (freshProviders >= providers.size) break
            }
        }
        collected
    } finally {
        signals.forEach { runCatching { it.cancel() } }
        listeners.forEach { (_, listener) -> runCatching { manager.removeUpdates(listener) } }
        channel.close()
    }
}

private fun reverseGeocode(context: Context, latitude: Double, longitude: Double): String {
    return runCatching {
        if (!Geocoder.isPresent()) return@runCatching ""
        @Suppress("DEPRECATION")
        Geocoder(context, Locale.CHINA)
            .getFromLocation(latitude, longitude, 1)
            ?.firstOrNull()
            ?.getAddressLine(0)
    }.getOrNull().orEmpty().ifBlank { "当前位置" }
}

/** 兼容旧调用处（位置签到）：返回（纬度, 经度, 反查地址），失败返回 null；同样使用主动新鲜定位 */
suspend fun readCurrentLocation(context: Context): Triple<Double, Double, String>? =
    when (val result = fetchFreshLocation(context)) {
        is LocationFetchResult.Success -> Triple(result.fix.latitude, result.fix.longitude, result.fix.address)
        is LocationFetchResult.Failure -> null
    }

/**
 * 打开官方学习通完成人脸/拍照等必须由官方 App 完成的校验：
 * 优先启动官方学习通（com.chaoxing.mobile），未安装则用浏览器打开智慧学工移动端入口。
 */
fun openOfficialChaoxing(context: Context): Boolean {
    val launch = runCatching {
        context.packageManager.getLaunchIntentForPackage(OFFICIAL_CHAOXING_PACKAGE)
    }.getOrNull()
    if (launch != null) {
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(launch) }.isSuccess) return true
    }
    val web = Intent(Intent.ACTION_VIEW, Uri.parse(OFFICIAL_XGXT_URL))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(web) }.isSuccess
}
