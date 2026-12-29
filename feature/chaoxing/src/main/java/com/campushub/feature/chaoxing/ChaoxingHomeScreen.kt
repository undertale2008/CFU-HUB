package com.campushub.feature.chaoxing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campushub.core.designsystem.CampusCard
import com.campushub.core.designsystem.CampusTopBar
import com.campushub.core.designsystem.LocalCampusStyle
import com.campushub.core.designsystem.SectionHeader
import com.campushub.service.chaoxing.protocol.ChaoxingAccount
import com.campushub.service.chaoxing.protocol.ChaoxingCourse

private const val ACCENT_COURSE = 0xFF3C7BF0
private const val ACCENT_TIMETABLE = 0xFF18A06B
private const val ACCENT_EVENING = 0xFFE8822A
private const val ACCENT_NOTICE = 0xFF8465F0

private data class ChaoxingEntry(
    val glyph: String,
    val accentArgb: Long,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit,
)

/**
 * 学习通一级首页：只保留「顶栏 + 账号卡 + 功能网格 + 页脚」。
 * 课程列表与通知列表下沉到二级页，通过后台预取在网格副标题展示数量。
 */
@Composable
internal fun HomeScreen(controller: ChaoxingController, onBack: () -> Unit) {
    val account = controller.account
    LaunchedEffect(Unit) { controller.ensureHomeDataLoaded() }

    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val gridColumns = if (screenWidthDp >= 600) 4 else 2

    val courses = controller.courses
    val notices = controller.notices
    val coursesSubtitle = when {
        controller.coursesLoading && courses.isEmpty() -> "正在加载课程…"
        courses.isNotEmpty() -> "在修 ${courses.size} 门 · 签到/作业"
        else -> "查看课程 · 签到 · 作业"
    }
    val noticesSubtitle = when {
        controller.noticesLoading && notices.isEmpty() -> "正在加载通知…"
        notices.isNotEmpty() -> "近 30 天 · ${notices.size} 条"
        else -> "近 30 天通知"
    }
    val entries = listOf(
        ChaoxingEntry(
            glyph = "课",
            accentArgb = ACCENT_COURSE,
            title = "我的课程",
            subtitle = coursesSubtitle,
            onClick = { controller.openCourses() },
        ),
        ChaoxingEntry(
            glyph = "表",
            accentArgb = ACCENT_TIMETABLE,
            title = "教务课表",
            subtitle = "本周课程 · 赤峰大学教务",
            onClick = { controller.openTimetable() },
        ),
        ChaoxingEntry(
            glyph = "点",
            accentArgb = ACCENT_EVENING,
            title = "晚点名打卡",
            subtitle = "22:30–23:30 · 查寝定位",
            onClick = { controller.openEveningCheck() },
        ),
        ChaoxingEntry(
            glyph = "信",
            accentArgb = ACCENT_NOTICE,
            title = "收件箱通知",
            subtitle = noticesSubtitle,
            onClick = { controller.openNotices() },
        ),
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
    ) {
        item {
            CampusTopBar(
                title = "学习通",
                subtitle = account?.let { "${it.name} · ${it.schoolName}" } ?: "已登录",
                onBack = onBack,
            )
        }
        item {
            AccountCard(
                account = account,
                onLogout = { controller.logout() },
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (controller.coursesError != null || controller.noticesError != null) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "部分数据加载失败",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    )
                    TextButton(
                        onClick = {
                            if (controller.coursesError != null) controller.loadCourses()
                            if (controller.noticesError != null) controller.loadNotices()
                        },
                    ) {
                        Text("重试")
                    }
                }
            }
        }
        item {
            Spacer(modifier = Modifier.height(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                entries.chunked(gridColumns).forEach { rowEntries ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        rowEntries.forEach { entry ->
                            ChaoxingGridTile(
                                entry = entry,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(gridColumns - rowEntries.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        item {
            Text(
                text = "只支持本人账号的课程查看与签到，不提供代签、自动签或模拟定位。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 20.dp, start = 4.dp, end = 4.dp),
            )
        }
    }
}

/** 紧凑账号卡：一行头像 + 姓名/学校·UID + 退出登录 */
@Composable
private fun AccountCard(
    account: ChaoxingAccount?,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CampusCard(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = account?.name?.trim().orEmpty().take(1).ifBlank { "学" },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account?.name ?: "学习通用户",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = listOfNotNull(
                        account?.schoolName?.takeIf { it.isNotBlank() },
                        account?.uid?.let { "UID $it" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onLogout) {
                Text("退出登录")
            }
        }
    }
}

/** 网格入口卡：与 ServicesScreen 的 ServiceGridTile 同一套圆角/底色/描边/glyph 徽标 */
@Composable
private fun ChaoxingGridTile(
    entry: ChaoxingEntry,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalCampusStyle.current
    val accent = Color(entry.accentArgb)
    val shape = tokens.tileShape
    Column(
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(tokens.tileColor)
            .border(tokens.tileBorder, shape)
            .clickable(onClick = entry.onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(accent.copy(alpha = if (tokens.dark) 0.24f else 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = entry.glyph,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = accent,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = entry.title,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = entry.subtitle,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** 二级页：我的课程（在修课程列表，点击进入课程详情） */
@Composable
internal fun CoursesScreen(controller: ChaoxingController) {
    val courses = controller.courses
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
    ) {
        item {
            CampusTopBar(
                title = "我的课程",
                subtitle = "在修课程 · 点击查看签到/作业",
                onBack = { controller.back() },
            )
        }
        item {
            SectionHeader(
                title = if (courses.isEmpty()) "在修课程" else "在修课程 · ${courses.size} 门",
                actionText = if (controller.coursesLoading) "刷新中…" else "刷新",
                onAction = { controller.loadCourses() },
            )
        }
        if (controller.coursesError != null) {
            item {
                CampusCard {
                    Text(
                        text = controller.coursesError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { controller.loadCourses() }) { Text("重试") }
                        OutlinedButton(onClick = { controller.logout() }) { Text("重新登录") }
                    }
                }
            }
        }
        when {
            controller.coursesLoading && courses.isEmpty() -> {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
            courses.isEmpty() && controller.coursesError == null -> {
                item {
                    CampusCard {
                        Text(
                            text = "没有查到在修课程。若刚开学尚未选课，可稍后刷新；若一直为空，请确认账号是否已加入班级。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            courses.isNotEmpty() -> {
                items(courses, key = { it.courseId + "_" + it.classId }) { course ->
                    CourseListCard(course = course, onClick = { controller.openCourse(course) })
                }
            }
        }
    }
}

@Composable
private fun CourseListCard(course: ChaoxingCourse, onClick: () -> Unit) {
    CampusCard(
        modifier = Modifier.padding(vertical = 4.dp),
        onClick = onClick,
    ) {
        Text(
            text = course.name,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = listOf(course.teacher, course.className)
                .filter { it.isNotBlank() }
                .joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 二级页：收件箱 · 通知（近 30 天通知列表） */
@Composable
internal fun NoticesScreen(controller: ChaoxingController) {
    val notices = controller.notices
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
    ) {
        item {
            CampusTopBar(
                title = "收件箱 · 通知",
                subtitle = if (notices.isEmpty()) "近 30 天通知" else "近 30 天 · 共 ${notices.size} 条",
                onBack = { controller.back() },
            )
        }
        item {
            SectionHeader(
                title = "通知",
                actionText = if (controller.noticesLoading) "加载中…" else "刷新",
                onAction = { controller.loadNotices() },
            )
        }
        if (controller.noticesError != null) {
            item {
                CampusCard {
                    Text(
                        text = controller.noticesError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(onClick = { controller.loadNotices() }) { Text("重试") }
                }
            }
        }
        when {
            controller.noticesLoading && notices.isEmpty() -> {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
            notices.isEmpty() && controller.noticesError == null -> {
                item {
                    CampusCard {
                        Text(
                            text = "近 30 天没有通知。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            notices.isNotEmpty() -> {
                items(notices, key = { it.id }) { notice ->
                    CampusCard(modifier = Modifier.padding(vertical = 4.dp)) {
                        Text(
                            text = notice.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (notice.content.isNotBlank()) {
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = notice.content,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (notice.timeMillis != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = formatDateTime(notice.timeMillis),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
