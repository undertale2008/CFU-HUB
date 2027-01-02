package com.campushub.service.contract

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SessionState(val label: String) {
    NOT_CONFIGURED("未接入"),
    LOGIN_REQUIRED("待登录"),
    ACTIVE("已登录"),
    EXPIRED("登录态过期"),
}

/** 一次主动登录态检测的结果；note 用于说明网络异常、无法确认等附加信息。 */
data class SessionCheck(
    val state: SessionState,
    val note: String? = null,
)

private val SESSION_EXPIRED_HINTS = listOf(
    "登录态",
    "登录失效",
    "登录已失效",
    "登录校验失败",
    "会话",
    "重新登录",
    "未登录",
    "认证失败",
    "token",
    "cookie",
    "失效",
    "过期",
)

/** 服务端错误文本是否明确指向登录态失效（用于把主动检测结果更新为 EXPIRED）。 */
fun String.looksLikeSessionExpired(): Boolean {
    val text = lowercase()
    return SESSION_EXPIRED_HINTS.any { text.contains(it) }
}

/** 主动检测失败时：明确过期则标记 EXPIRED，否则保留本地状态并附上未能确认的原因。 */
fun String.toSessionCheck(local: SessionState): SessionCheck =
    if (looksLikeSessionExpired()) SessionCheck(SessionState.EXPIRED, this) else SessionCheck(local, this)

interface CampusService {
    val descriptor: ServiceDescriptor

    /**
     * 当前真实登录态。M0 阶段全部返回 [SessionState.NOT_CONFIGURED]；
     * 协议接入后由各服务模块覆盖。
     */
    suspend fun sessionState(): SessionState = SessionState.NOT_CONFIGURED

    /**
     * 主动向服务端确认登录态（“一键检测”使用）。默认只读本地登录态；
     * 协议接入后可覆盖为轻量的服务端校验，网络失败时保留本地状态并返回 note。
     */
    suspend fun checkSession(): SessionCheck = SessionCheck(sessionState())

    suspend fun logout() = Unit
}

interface ServiceRegistry {
    val services: StateFlow<List<CampusService>>

    fun find(id: String): CampusService?
}

class DefaultServiceRegistry(
    services: List<CampusService>,
) : ServiceRegistry {
    private val ordered = services.sortedBy { SERVICE_ORDER.indexOf(it.descriptor.id) }
    private val state = MutableStateFlow(ordered)

    override val services: StateFlow<List<CampusService>> = state.asStateFlow()

    override fun find(id: String): CampusService? = state.value.firstOrNull { it.descriptor.id == id }

    private companion object {
        val SERVICE_ORDER = listOf(
            "chaoxing",
            "quzhi",
            "tmall",
            "pangguai",
            "daomeng",
            "wanxiao",
        )
    }
}
