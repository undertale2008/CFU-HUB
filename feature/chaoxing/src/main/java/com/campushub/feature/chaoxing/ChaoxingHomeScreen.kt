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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.campushub.core.designsystem.CampusSharedKeys
import com.campushub.core.designsystem.CampusTopBar
import com.campushub.core.designsystem.LocalCampusStyle
import com.campushub.core.designsystem.SectionHeader
import com.campushub.core.designsystem.campusSharedBounds
import com.campushub.service.chaoxing.protocol.ChaoxingCourse

private const val ACCENT_COURSE = 0xFF3C7BF0
private const val ACCENT_TIMETABLE = 0xFF18A06B
private const val ACCENT_EVENING = 0xFFE8822A
private const val ACCENT_NOTICE = 0xFF8465F0

private data class ChaoxingEntry(
    val icon: ImageVector,
    val accentArgb: Long,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit,
)

@Composable
internal fun HomeScreen(controller: ChaoxingController, onBack: () -> Unit) {
    val account = controller.account

    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val gridColumns = if (screenWidthDp >= 720) 4 else 2

    val courses = controller.courses
    val notices = controller.notices
    val coursesSubtitle = when {
        controller.coursesLoading && courses.isEmpty() -> "正在加载课程…"
        controller.coursesError != null -> "加载失败"
        else -> "在修 ${courses.size} 门"
    }
    val noticesSubtitle = when {
        controller.noticesLoading && notices.isEmpty() -> "正在加载通知…"
        controller.noticesError != null -> "同步失败 · 重试"
        notices.any { it.unread } -> "${notices.count { it.unread }} 条未读"
        else -> "近 ${controller.noticeDays} 天 ${notices.size} 条"
    }
    val entries = listOf(
        ChaoxingEntry(
            icon = Icons.Default.Email,
            accentArgb = ACCENT_NOTICE,
            title = "收件箱",
            subtitle = noticesSubtitle,
            onClick = controller::openNotices,
        ),
        ChaoxingEntry(
            icon = Icons.Default.LocationOn,
            accentArgb = ACCENT_EVENING,
            title = "晚点名打卡",
            subtitle = controller.eveningCheck?.windowText?.takeIf { it.isNotBlank() } ?: "查寝定位",
            onClick = controller::openEveningCheck,
        ),
        ChaoxingEntry(
            icon = Icons.Default.DateRange,
            accentArgb = ACCENT_TIMETABLE,
            title = "课表",
            subtitle = controller.timetable?.let { "第 ${it.week} 周" } ?: "本周课程",
            onClick = { controller.openTimetable() },
        ),
        ChaoxingEntry(
            icon = Icons.AutoMirrored.Filled.List,
            accentArgb = ACCENT_COURSE,
            title = "我的课程",
            subtitle = coursesSubtitle,
            onClick = controller::openCourses,
        ),
    )
    val works = controller.showingWorks
    val feed = rememberTaskFeed()
    val busy = controller.coursesLoading || controller.feedLoading
    val colors = MaterialTheme.colorScheme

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
            Spacer(modifier = Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            TabRow(
                selectedTabIndex = if (works) 1 else 0,
                containerColor = Color.Transparent,
                modifier = Modifier.padding(top = 12.dp),
            ) {
                listOf("签到", "作业").forEachIndexed { index, label ->
                    val selected = works == (index == 1)
                    Tab(
                        selected = selected,
                        onClick = { if (!selected) controller.selectFeed(index == 1) },
                        selectedContentColor = colors.primary,
                        unselectedContentColor = colors.onSurfaceVariant,
                        text = { Text(label, style = MaterialTheme.typography.titleMedium) },
                    )
                }
            }
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            SectionHeader(
                title = if (works) "课程作业" else "课堂签到",
                actionText = if (busy) "同步中…" else "刷新",
                onAction = { controller.refreshSelectedFeed() },
            )
            if (controller.feedFailures > 0) {
                Text(
                    "${controller.feedFailures} 门课程未能同步，请刷新重试",
                    color = colors.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        val empty = if (works) controller.homeWorks.isEmpty() else controller.homeSigns.isEmpty()
        if (empty && !busy && controller.feedFailures == 0 && controller.coursesError == null) {
            item {
                CampusCard {
                    Text(when {
                        courses.isEmpty() -> "暂无在修课程"
                        works -> "暂无作业"
                        else -> "暂无签到活动"
                    }, color = colors.onSurfaceVariant)
                }
            }
        } else if (works) {
            workFeed(feed, controller, controller.homeWorks, showCourse = true)
        } else {
            signFeed(feed, controller, controller.homeSigns, showCourse = true)
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("仅本人确认后提交", modifier = Modifier.weight(1f),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = controller::logout) { Text("退出登录") }
            }
        }
    }
}

@Composable
private fun ChaoxingGridTile(
    entry: ChaoxingEntry,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalCampusStyle.current
    val accent = Color(entry.accentArgb)
    val shape = tokens.tileShape
    Row(
        modifier = modifier
            .heightIn(min = 78.dp)
            .clip(shape)
            .background(tokens.tileColor)
            .border(tokens.tileBorder, shape)
            .clickable(onClick = entry.onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(accent.copy(alpha = if (tokens.dark) 0.24f else 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            val tint = if (tokens.dark) androidx.compose.ui.graphics.lerp(accent, Color.White, 0.45f) else accent
            Icon(entry.icon, null, tint = tint, modifier = Modifier.size(20.dp))
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column {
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
        modifier = Modifier
            .campusSharedBounds(CampusSharedKeys.chaoxingCourse(course.courseId, course.classId))
            .padding(vertical = 4.dp),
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

/** 二级页：收件箱通知，可切换历史范围。 */
@Composable
internal fun NoticesScreen(controller: ChaoxingController) {
    val notices = controller.notices
    val days = controller.noticeDays
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
    ) {
        item {
            CampusTopBar(
                title = "收件箱 · 通知",
                subtitle = "近 $days 天 · 共 ${notices.size} 条 · ${notices.count { it.unread }} 条未读",
                onBack = { controller.back() },
            )
        }
        item {
            SectionHeader(
                title = controller.noticeSyncedAt?.let { "上次同步 ${formatDateTime(it)}" } ?: "通知",
                actionText = if (controller.noticesLoading) "加载中…" else "刷新",
                onAction = { controller.loadNotices() },
            )
            TextButton(enabled = !controller.noticesLoading,
                onClick = { controller.loadNotices(if (days == 30) 365 else 30) }) {
                Text(if (days == 30) "查看近一年通知" else "仅看近 30 天")
            }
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
                            text = "近 $days 天没有通知。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            notices.isNotEmpty() -> {
                items(notices, key = { it.id }) { notice ->
                    var expanded by remember(notice.id) { mutableStateOf(false) }
                    CampusCard(modifier = Modifier.padding(vertical = 4.dp), onClick = { expanded = !expanded }) {
                        Text(
                            text = (if (notice.unread) "未读 · " else "") + notice.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = if (expanded) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (notice.content.isNotBlank()) {
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = notice.content,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (expanded) Int.MAX_VALUE else 3,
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
