package com.campushub.feature.me

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.campushub.core.common.AppInfo
import com.campushub.core.data.TestModeLogs
import com.campushub.core.designsystem.CampusCard
import com.campushub.core.designsystem.CampusGroupCard
import com.campushub.core.designsystem.CampusListItem
import com.campushub.core.designsystem.CampusPageScaffold
import com.campushub.core.designsystem.CampusSpacing
import com.campushub.core.designsystem.FooterNote
import com.campushub.core.designsystem.GlyphBadge
import com.campushub.core.designsystem.Hairline
import com.campushub.core.designsystem.LocalDockInsets
import com.campushub.core.designsystem.SectionHeader
import com.campushub.core.designsystem.StateTag
import com.campushub.core.designsystem.StateTone
import com.campushub.service.contract.CampusService
import com.campushub.service.contract.SessionState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun stateLabel(state: SessionState): String = when (state) {
    SessionState.ACTIVE -> "已登录"
    SessionState.LOGIN_REQUIRED -> "待登录"
    SessionState.EXPIRED -> "登录态过期"
    SessionState.NOT_CONFIGURED -> "未接入"
}

internal fun stateTone(state: SessionState): StateTone = when (state) {
    SessionState.ACTIVE -> StateTone.POSITIVE
    SessionState.LOGIN_REQUIRED -> StateTone.WARNING
    SessionState.EXPIRED -> StateTone.ERROR
    SessionState.NOT_CONFIGURED -> StateTone.NEUTRAL
}

private fun actionLabel(state: SessionState): String = when (state) {
    SessionState.ACTIVE -> "退出"
    SessionState.LOGIN_REQUIRED -> "去登录"
    SessionState.EXPIRED -> "重新登录"
    SessionState.NOT_CONFIGURED -> "查看"
}

/**
 * 「我的」一级页（参考不高山上 profile_page 的结构）：
 * 1. 顶部默认主账号卡「学习通」（登录状态 / 学号复制 / 打开 / 退出）；
 * 2. 一键检测所有服务登录态，其他服务的登录态仍保留在一级页；
 * 3. 外观、桌面小组件、备份与恢复、关于收进二级页面。
 */
@Composable
fun MeScreen(
    services: List<CampusService>,
    sessionStates: Map<String, SessionState>,
    chaoxingName: String?,
    chaoxingStudentNo: String? = null,
    sessionCheckInProgress: Boolean = false,
    lastSessionCheckAt: Long? = null,
    sessionCheckNotes: Map<String, String> = emptyMap(),
    onCheckSessions: () -> Unit = {},
    onOpenService: (String) -> Unit,
    onLogout: (String) -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenWidgets: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenAbout: () -> Unit,
    testModeEnabled: Boolean = false,
    onTestModeChange: (Boolean) -> Unit = {},
) {
    val chaoxingState = sessionStates["chaoxing"] ?: SessionState.NOT_CONFIGURED
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var logBytes by remember { mutableStateOf(0L) }
    var exporting by remember { mutableStateOf(false) }
    val logPath = remember(context) { TestModeLogs.currentFile(context).absolutePath }
    LaunchedEffect(testModeEnabled) {
        while (true) {
            logBytes = withContext(Dispatchers.IO) { TestModeLogs.totalBytes(context) }
            delay(2000L)
        }
    }
    val exportLogs: () -> Unit = {
        if (!exporting) {
            exporting = true
            scope.launch {
                val result = withContext(Dispatchers.IO) { TestModeLogs.export(context) }
                exporting = false
                val message = result.fold(
                    onSuccess = { "日志已导出：$it" },
                    onFailure = { "导出失败：${it.message ?: "未知错误"}" },
                )
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }
    // 常用优先，未接入的占位服务放最后
    val otherServiceOrder = listOf("wanxiao", "quzhi", "tmall", "daomeng", "pangguai")
    val otherServices = services
        .filter { it.descriptor.id != "chaoxing" }
        .sortedBy { service ->
            otherServiceOrder.indexOf(service.descriptor.id)
                .let { if (it < 0) Int.MAX_VALUE else it }
        }

    CampusPageScaffold(title = "我的", subtitle = "${AppInfo.NAME} · ${AppInfo.VERSION_NAME}") {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp + LocalDockInsets.current.bottom),
        ) {
            item(key = "primary-account") {
                PrimaryAccountCard(
                    state = chaoxingState,
                    accountName = chaoxingName,
                    studentNo = chaoxingStudentNo,
                    onOpen = { onOpenService("chaoxing") },
                    onLogout = { onLogout("chaoxing") },
                    modifier = Modifier.padding(horizontal = CampusSpacing.page, vertical = 8.dp),
                )
            }

            item(key = "session-check") {
                SessionCheckCard(
                    services = services,
                    sessionStates = sessionStates,
                    checking = sessionCheckInProgress,
                    lastCheckedAt = lastSessionCheckAt,
                    notes = sessionCheckNotes,
                    onCheck = onCheckSessions,
                    modifier = Modifier.padding(horizontal = CampusSpacing.page, vertical = 4.dp),
                )
            }

            if (otherServices.isNotEmpty()) {
                item(key = "accounts-header") {
                    SectionHeader(
                        title = "其他服务登录态",
                        modifier = Modifier.padding(horizontal = CampusSpacing.page - 4.dp),
                    )
                }
                item(key = "accounts") {
                    CampusGroupCard(modifier = Modifier.padding(horizontal = CampusSpacing.page)) {
                        otherServices.forEachIndexed { index, service ->
                            val id = service.descriptor.id
                            val state = sessionStates[id] ?: SessionState.NOT_CONFIGURED
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CampusListItem(
                                    title = service.descriptor.name,
                                    glyph = service.descriptor.glyph,
                                    accentArgb = service.descriptor.accentArgb,
                                    trailingText = stateLabel(state),
                                    trailingTone = stateTone(state),
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        if (state == SessionState.ACTIVE) onLogout(id) else onOpenService(id)
                                    },
                                )
                                TextButton(
                                    onClick = {
                                        if (state == SessionState.ACTIVE) onLogout(id) else onOpenService(id)
                                    },
                                ) {
                                    Text(actionLabel(state))
                                }
                            }
                            if (index != otherServices.lastIndex) Hairline()
                        }
                    }
                }
            }

            item(key = "menu-header") {
                SectionHeader(
                    title = "设置与更多",
                    modifier = Modifier.padding(horizontal = CampusSpacing.page - 4.dp),
                )
            }
            item(key = "menu") {
                CampusGroupCard(modifier = Modifier.padding(horizontal = CampusSpacing.page)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = CampusSpacing.rowVertical),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlyphBadge(glyph = "测", accentArgb = 0xFFE0A030, size = 40.dp, fontSize = 16)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "测试模式",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (testModeEnabled) {
                                    "正在记录运行日志与帧时间，关闭后停止"
                                } else {
                                    "持续记录运行日志与帧时间（含协议与崩溃），默认关闭"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = testModeEnabled, onCheckedChange = onTestModeChange)
                    }
                    Hairline()
                    CampusListItem(
                        title = "导出日志",
                        subtitle = if (logBytes > 0L) {
                            "当前 ${TestModeLogs.formatSize(logBytes)} · 导出到 Download/CFU-HUB-logs"
                        } else {
                            "暂无日志，开启测试模式后生成"
                        },
                        glyph = "导",
                        accentArgb = 0xFF4FA3C4,
                        trailingText = if (exporting) "导出中" else "›",
                        trailingTone = StateTone.NEUTRAL,
                        onClick = if (logBytes > 0L && !exporting) exportLogs else null,
                    )
                    Hairline()
                    CampusListItem(
                        title = "外观",
                        subtitle = "主题色 · 深浅 · 界面风格",
                        glyph = "外",
                        accentArgb = 0xFF3A86FF,
                        trailingText = "›",
                        trailingTone = StateTone.NEUTRAL,
                        onClick = onOpenAppearance,
                    )
                    Hairline()
                    CampusListItem(
                        title = "桌面小组件",
                        subtitle = "下一节课 · 今明课表（后续版本）",
                        glyph = "件",
                        accentArgb = 0xFF4FA3C4,
                        trailingText = "›",
                        trailingTone = StateTone.NEUTRAL,
                        onClick = onOpenWidgets,
                    )
                    Hairline()
                    CampusListItem(
                        title = "备份与恢复",
                        subtitle = "课表与设置的本机备份（后续版本）",
                        glyph = "备",
                        accentArgb = 0xFF8B7CF6,
                        trailingText = "›",
                        trailingTone = StateTone.NEUTRAL,
                        onClick = onOpenBackup,
                    )
                    Hairline()
                    CampusListItem(
                        title = "关于",
                        subtitle = "版本 ${AppInfo.VERSION_NAME} · 开发者 · 检查更新",
                        glyph = "关",
                        accentArgb = 0xFF6488C4,
                        trailingText = "›",
                        trailingTone = StateTone.NEUTRAL,
                        onClick = onOpenAbout,
                    )
                }
            }
            item(key = "test-mode-info") {
                Column(modifier = Modifier.padding(horizontal = CampusSpacing.page)) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "日志位置：$logPath\n" +
                            "当前大小：${TestModeLogs.formatSize(logBytes)}（最多保留 4 个文件，每个 512 KB）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FooterNote("测试模式日志仅保存在本机，可能包含账号、Cookie、学号、设备号等敏感信息；导出或分享前请自行检查，应用不会自动上传。")
            }
            item(key = "footer") {
                Spacer(modifier = Modifier.height(6.dp))
                FooterNote("${AppInfo.NAME} · ${AppInfo.VERSION_NAME} · 账号与数据仅保存在本机")
            }
        }
    }
}

/** 一键检测所有服务登录态：不改变原有逐项列表，只提供主动校验和汇总。 */
@Composable
private fun SessionCheckCard(
    services: List<CampusService>,
    sessionStates: Map<String, SessionState>,
    checking: Boolean,
    lastCheckedAt: Long?,
    notes: Map<String, String>,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val states = services.map { sessionStates[it.descriptor.id] ?: SessionState.NOT_CONFIGURED }
    val active = states.count { it == SessionState.ACTIVE }
    val loginRequired = states.count { it == SessionState.LOGIN_REQUIRED }
    val expired = states.count { it == SessionState.EXPIRED }
    val notConfigured = states.count { it == SessionState.NOT_CONFIGURED }
    val names = remember(services) { services.associate { it.descriptor.id to it.descriptor.name } }
    val noteLines = remember(notes, names) {
        notes.mapNotNull { (id, message) ->
            names[id]?.let { name ->
                val firstLine = message.lineSequence().firstOrNull().orEmpty().take(110)
                "$name：$firstLine"
            }
        }
    }
    val summary = "已登录 $active · 待登录 $loginRequired · 过期 $expired · 未接入 $notConfigured"
    val status = when {
        checking -> "正在向各服务确认…"
        lastCheckedAt != null -> "上次检测 ${formatSessionCheckTime(lastCheckedAt)} · $summary"
        else -> "尚未检测 · $summary"
    }

    CampusCard(modifier = modifier, contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "登录态检测",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "确认所有服务当前是否仍然登录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = onCheck,
                enabled = !checking,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                if (checking) {
                    CircularProgressIndicator(
                        modifier = Modifier.width(15.dp).height(15.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("检测中")
                } else {
                    Text("一键检测")
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = status,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (noteLines.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            noteLines.take(4).forEach { line ->
                Text(
                    text = "· $line",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (noteLines.size > 4) {
                Text(
                    text = "· 另有 ${noteLines.size - 4} 项未能确认",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun formatSessionCheckTime(millis: Long): String =
    runCatching {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
    }.getOrDefault("")

/** 顶部默认主账号卡：学习通（参考不高山上 LoginStatusCard：大头像 + 状态 + 操作） */
@Composable
private fun PrimaryAccountCard(
    state: SessionState,
    accountName: String?,
    studentNo: String?,
    onOpen: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    CampusCard(modifier = modifier, contentPadding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphBadge(glyph = "学", accentArgb = 0xFFE8633F, size = 56.dp, fontSize = 22)
            Spacer(modifier = Modifier.width(14.dp))
            androidx.compose.foundation.layout.Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "学习通",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    StateTag(text = stateLabel(state), tone = stateTone(state))
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = when {
                        state == SessionState.ACTIVE && !accountName.isNullOrBlank() -> accountName
                        state == SessionState.ACTIVE -> "已登录 · 课表、作业与签到已同步"
                        state == SessionState.EXPIRED -> "登录态已过期，重新登录后同步课表"
                        else -> "默认账号：登录后同步课表、作业、签到与晚点名"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state == SessionState.ACTIVE) {
                    Spacer(modifier = Modifier.height(4.dp))
                    if (!studentNo.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .clickable {
                                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("学号", studentNo))
                                    Toast.makeText(context, "已复制学号", Toast.LENGTH_SHORT).show()
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "学号：$studentNo",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "点击复制",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else {
                        Text(
                            text = "学号未获取，点下方“一键检测”",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        if (state == SessionState.ACTIVE) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onOpen) { Text("打开学习通") }
                Spacer(modifier = Modifier.width(4.dp))
                TextButton(onClick = onLogout) { Text("退出登录") }
            }
        } else {
            Button(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
                Text(if (state == SessionState.EXPIRED) "重新登录学习通" else "登录学习通")
            }
        }
    }
}
