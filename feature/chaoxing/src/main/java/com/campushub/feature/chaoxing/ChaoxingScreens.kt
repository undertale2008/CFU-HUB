package com.campushub.feature.chaoxing

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaRecorder
import android.net.Uri
import android.provider.OpenableColumns
import android.location.Geocoder
import android.location.LocationManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.campushub.core.designsystem.CampusCard
import com.campushub.core.designsystem.CampusTopBar
import com.campushub.core.designsystem.Hairline
import com.campushub.core.designsystem.LabelValueRow
import com.campushub.core.designsystem.Pill
import com.campushub.core.designsystem.SectionHeader
import com.campushub.service.chaoxing.protocol.ChaoxingActivity
import com.campushub.service.chaoxing.protocol.ChaoxingClient
import com.campushub.service.chaoxing.protocol.ChaoxingEveningCheck
import com.campushub.service.chaoxing.protocol.ChaoxingGeo
import com.campushub.service.chaoxing.protocol.ChaoxingJwLesson
import com.campushub.service.chaoxing.protocol.ChaoxingJwTimetable
import com.campushub.service.chaoxing.protocol.ChaoxingPreSignStatus
import com.campushub.service.chaoxing.protocol.ChaoxingSignType
import com.campushub.service.chaoxing.protocol.ChaoxingWorkDetail
import com.campushub.service.chaoxing.protocol.ChaoxingWorkQuestion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChaoxingFlow(client: ChaoxingClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val controller = remember { ChaoxingController(client, scope) }
    when (val stage = controller.stage) {
        ChaoxingStage.Boot -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        ChaoxingStage.Login -> LoginScreen(controller = controller, onBack = onBack)
        ChaoxingStage.Home -> {
            BackHandler { onBack() }
            HomeScreen(controller = controller, onBack = onBack)
        }
        is ChaoxingStage.Course -> {
            BackHandler { controller.back() }
            CourseScreen(controller = controller, stage = stage)
        }
        is ChaoxingStage.Work -> {
            BackHandler { controller.back() }
            WorkDetailScreen(controller = controller, stage = stage)
        }
        ChaoxingStage.Timetable -> {
            BackHandler { controller.back() }
            TimetableScreen(controller = controller)
        }
        ChaoxingStage.EveningCheck -> {
            BackHandler { controller.back() }
            EveningCheckScreen(controller = controller)
        }
    }
    controller.dialog?.let { state ->
        SignDialog(controller = controller, state = state)
    }
}

@Composable
private fun LoginScreen(controller: ChaoxingController, onBack: () -> Unit) {
    var uname by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
    ) {
        item {
            CampusTopBar(
                title = "学习通",
                subtitle = "本人账号登录 · 仅本机使用",
                onBack = onBack,
            )
        }
        item {
            CampusCard(modifier = Modifier.padding(top = 8.dp)) {
                Text(
                    text = "登录信息只保存在这台手机",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "客户端用你的学习通账号走官方登录接口，登录后只保存加密的登录态（Cookie），不保存密码，不经过任何第三方服务器。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            SectionHeader(title = "账号登录")
        }
        item {
            CampusCard {
                OutlinedTextField(
                    value = uname,
                    onValueChange = { uname = it },
                    label = { Text("手机号 / 学习通账号") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!controller.loginError.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = controller.loginError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = { controller.login(uname, password) },
                    enabled = uname.isNotBlank() && password.isNotBlank() && !controller.loginBusy,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(if (controller.loginBusy) "登录中…" else "登录")
                }
            }
        }
        item {
            Text(
                text = "若账号开启了滑块或短信验证，本版本会登录失败；可先在官方 App 登录一次，或等后续版本接入网页登录。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp),
            )
        }
    }
}

@Composable
private fun HomeScreen(controller: ChaoxingController, onBack: () -> Unit) {
    val account = controller.account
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
            CampusCard(modifier = Modifier.padding(top = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = account?.name ?: "学习通用户",
                            style = MaterialTheme.typography.titleMedium,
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
                        )
                    }
                    TextButton(onClick = { controller.logout() }) {
                        Text("退出登录")
                    }
                }
            }
        }
        item {
            Spacer(modifier = Modifier.height(10.dp))
            CampusCard(onClick = { controller.openTimetable() }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "教务课表",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "赤峰大学教务 · 本周课程与节次时间（学校 SSO 自动完成）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "查看",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        item {
            CampusCard(
                modifier = Modifier.padding(top = 8.dp),
                onClick = { controller.openEveningCheck() },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "晚点名打卡",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "赤峰大学智慧学工 · 查寝定位打卡（22:30–23:30，仅本人真实定位）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "查看",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        item {
            Spacer(modifier = Modifier.height(6.dp))
            SectionHeader(
                title = "我的课程",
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
        } else if (controller.coursesLoading && controller.courses.isEmpty()) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
        } else if (controller.courses.isEmpty()) {
            item {
                CampusCard {
                    Text(
                        text = "没有查到在修课程。若刚开学尚未选课，可稍后刷新；若一直为空，请确认账号是否已加入班级。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(controller.courses, key = { it.courseId + "_" + it.classId }) { course ->
                CampusCard(
                    modifier = Modifier.padding(vertical = 4.dp),
                    onClick = { controller.openCourse(course) },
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
        }
        item {
            SectionHeader(
                title = "收件箱 · 通知",
                actionText = if (controller.noticesLoading) "加载中…" else "刷新",
                onAction = { controller.loadNotices() },
            )
        }
        when {
            controller.noticesError != null -> {
                item {
                    CampusCard {
                        Text(
                            text = controller.noticesError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            controller.notices.isEmpty() -> {
                item {
                    CampusCard {
                        Text(
                            text = if (controller.noticesLoading) "正在加载通知…" else "近 30 天没有通知。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            else -> {
                items(controller.notices, key = { it.id }) { notice ->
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
        item {
            Text(
                text = "只支持本人账号的课程查看与签到，不提供代签、自动签或模拟定位。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 14.dp, start = 4.dp, end = 4.dp),
            )
        }
    }
}

@Composable
private fun CourseScreen(controller: ChaoxingController, stage: ChaoxingStage.Course) {
    val course = stage.course
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
    ) {
        item {
            CampusTopBar(
                title = course.name,
                subtitle = listOf(course.teacher, course.className).filter { it.isNotBlank() }.joinToString(" · "),
                onBack = { controller.back() },
            )
        }
        item {
            SectionHeader(
                title = "签到活动（近 7 天）",
                actionText = if (stage.loading) "刷新中…" else "刷新",
                onAction = { controller.reloadActivities() },
            )
        }
        when {
            stage.loading && stage.activities.isEmpty() -> {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
            stage.error != null -> {
                item {
                    CampusCard {
                        Text(
                            text = stage.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(onClick = { controller.reloadActivities() }) { Text("重试") }
                    }
                }
            }
            stage.activities.isEmpty() -> {
                item {
                    CampusCard {
                        Text(
                            text = "这门课近 7 天没有签到活动。老师发起签到后，下拉刷新或点右上角“刷新”即可看到。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            else -> {
                items(stage.activities, key = { it.activeId }) { activity ->
                    ActivityCard(activity = activity, onClick = { controller.openSign(activity) })
                }
            }
        }
        item { SectionHeader(title = "作业") }
        item {
            CampusCard {
                when {
                    stage.tasksError != null -> Text(
                        text = stage.tasksError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    stage.works.isEmpty() -> Text(
                        text = if (stage.loading) "正在加载作业…" else "暂未查到作业。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> Column {
                        stage.works.forEachIndexed { index, work ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { controller.openWork(stage.course, work) }
                                    .padding(vertical = 2.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = work.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (work.status.isNotBlank()) {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Pill(
                                            text = work.status,
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "点击查看题目" + if (work.status == "未交" || work.status == "未提交") " / 作答" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            if (index != stage.works.lastIndex) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Hairline()
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                        }
                    }
                }
            }
        }
        item { SectionHeader(title = "考试") }
        item {
            CampusCard {
                when {
                    stage.loading && stage.exams.isEmpty() -> Text(
                        text = "正在加载考试…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    stage.exams.isEmpty() -> Text(
                        text = "暂未查到考试安排。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> Column {
                        stage.exams.forEachIndexed { index, exam ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = exam.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (exam.status.isNotBlank()) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Pill(
                                        text = exam.status,
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                            if (index != stage.exams.lastIndex) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Hairline()
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                        }
                    }
                }
            }
        }
        item {
            Text(
                text = "点击活动后先做签到前检查（不产生签到），确认无误再点“确认签到”才会真正提交。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 14.dp, start = 4.dp, end = 4.dp),
            )
        }
    }
}

@Composable
private fun ActivityCard(activity: ChaoxingActivity, onClick: () -> Unit) {
    CampusCard(
        modifier = Modifier.padding(vertical = 4.dp),
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = activity.title.ifBlank { activity.signType.label },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (activity.ongoing) {
                Pill(
                    text = "进行中",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            } else {
                Pill(
                    text = "已结束",
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(
                text = activity.signType.label,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "${formatDateTime(activity.startTime)} - ${formatTimeOnly(activity.endTime)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SignDialog(controller: ChaoxingController, state: SignDialogState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val type = state.signType
    val info = state.info
    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.any { it }) {
            scope.launch {
                val location = readCurrentLocation(context)
                if (location != null) {
                    controller.updateLocation(location.first, location.second, location.third)
                } else {
                    controller.updateDialog {
                        it.copy(
                            message = "获取位置失败：请确认已开启系统定位并到空旷处重试",
                            messageIsError = true,
                        )
                    }
                }
            }
        } else {
            controller.updateDialog {
                it.copy(message = "未授予定位权限，无法提交位置签到", messageIsError = true)
            }
        }
    }

    val unsupportedReason: String? = when {
        type == ChaoxingSignType.QR_CODE -> "二维码签到需要扫描老师展示的二维码，本版本请用官方客户端完成。"
        type == ChaoxingSignType.UNKNOWN -> "无法识别这场签到的类型，请用官方客户端完成。"
        info?.needFace == true -> "这场签到需要人脸识别，请用官方客户端完成。"
        info?.needPhoto == true -> "这场签到需要拍照上传，请用官方客户端完成。"
        info?.needCaptcha == true -> "老师开启了安全验证，请按提示在官方客户端完成。"
        else -> null
    }
    val canConfirm = !state.loading && !state.busy && !state.signed &&
        state.preStatus == ChaoxingPreSignStatus.READY &&
        unsupportedReason == null &&
        ((type != ChaoxingSignType.GESTURE && type != ChaoxingSignType.PASSWORD) || state.code.isNotBlank()) &&
        (type != ChaoxingSignType.LOCATION || (state.latitude != null && state.longitude != null))

    AlertDialog(
        onDismissRequest = { if (!state.busy) controller.dismissDialog() },
        title = {
            Text(text = state.activity.title.ifBlank { "签到" })
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "${state.activity.courseName} · ${type.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val start = state.activity.startTime
                val end = state.activity.endTime
                if (start != null || end != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${formatDateTime(start)} - ${formatTimeOnly(end)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Hairline()
                Spacer(modifier = Modifier.height(10.dp))

                when {
                    state.loading -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.width(18.dp).height(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "正在检查签到状态…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    else -> {
                        val pre = state.preStatus
                        if (pre != null) {
                            LabelValueRow(label = "签到前检查", value = pre.label)
                            Hairline()
                        }
                        if (state.message != null && !state.signed) {
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.messageIsError) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        if (state.signed) {
                            Text(
                                text = "✓ 签到成功",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else if (unsupportedReason != null) {
                            Text(
                                text = unsupportedReason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (pre == ChaoxingPreSignStatus.READY || pre == null) {
                            if (type == ChaoxingSignType.GESTURE || type == ChaoxingSignType.PASSWORD) {
                                OutlinedTextField(
                                    value = state.code,
                                    onValueChange = { value ->
                                        controller.updateDialog { it.copy(code = value.take(24)) }
                                    },
                                    label = {
                                        Text(if (type == ChaoxingSignType.GESTURE) "老师给出的手势顺序" else "签到码")
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                            if (type == ChaoxingSignType.LOCATION) {
                                val latitude = state.latitude
                                val longitude = state.longitude
                                if (latitude != null && longitude != null) {
                                    Text(
                                        text = "已获取位置：${"%.5f".format(latitude)}, ${"%.5f".format(longitude)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (state.address.isNotBlank()) {
                                        Text(
                                            text = state.address,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        locationLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                            ),
                                        )
                                    },
                                    enabled = !state.busy,
                                ) {
                                    Text(if (latitude == null) "获取当前位置" else "重新定位")
                                }
                                if (info?.locationLatitude != null && info.locationLongitude != null) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = "老师设置的签到点：${"%.5f".format(info.locationLatitude)}, " +
                                            "${"%.5f".format(info.locationLongitude)}" +
                                            if (info.locationRange > 0) "（范围 ${info.locationRange} 米）" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (type == ChaoxingSignType.NORMAL) {
                                Text(
                                    text = "此签到为普通点击签到，确认后将使用你的账号提交签到。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else if (pre == ChaoxingPreSignStatus.ALREADY_SIGNED) {
                            Text(
                                text = "这场签到已经完成了，无需重复签到。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (pre == ChaoxingPreSignStatus.EXPIRED) {
                            Text(
                                text = "签到已截止或老师已结束本场签到。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (pre == ChaoxingPreSignStatus.NO_PERMISSION) {
                            Text(
                                text = "当前账号不在该班级中，无法签到。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { controller.confirmSign() },
                enabled = canConfirm,
            ) {
                Text(if (state.busy) "提交中…" else "确认签到")
            }
        },
        dismissButton = {
            TextButton(
                onClick = { controller.dismissDialog() },
                enabled = !state.busy,
            ) {
                Text(if (state.signed) "关闭" else "取消")
            }
        },
    )
}

@Composable
private fun WorkDetailScreen(controller: ChaoxingController, stage: ChaoxingStage.Work) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val detail = controller.workDetail
    var selected by remember { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var blankValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var essayTexts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var imagesByQuestion by remember { mutableStateOf<Map<String, List<PendingWorkImage>>>(emptyMap()) }
    var filesByQuestion by remember { mutableStateOf<Map<String, List<PendingWorkFile>>>(emptyMap()) }
    var attachTarget by remember { mutableStateOf<String?>(null) }
    var showConfirm by remember { mutableStateOf(false) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }

    fun addImage(target: String, image: PendingWorkImage) {
        imagesByQuestion = imagesByQuestion + (target to (imagesByQuestion[target].orEmpty() + image))
    }
    fun addFile(target: String, file: PendingWorkFile) {
        filesByQuestion = filesByQuestion + (target to (filesByQuestion[target].orEmpty() + file))
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = attachTarget
        if (uri != null && target != null) {
            scope.launch {
                val image = withContext(Dispatchers.IO) {
                    runCatching { readWorkImage(context, uri) }.getOrNull()
                }
                if (image != null) {
                    addImage(target, image)
                    controller.setWorkNotice(null, false)
                } else {
                    controller.setWorkNotice("读取图片失败，请换一张图片重试", true)
                }
            }
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        val target = attachTarget
        cameraUri = null
        if (ok && uri != null && target != null) {
            scope.launch {
                val image = withContext(Dispatchers.IO) {
                    runCatching { readWorkImage(context, uri) }.getOrNull()
                }
                if (image != null) {
                    addImage(target, image)
                    controller.setWorkNotice(null, false)
                } else {
                    controller.setWorkNotice("读取拍照结果失败，请重试或从相册选择", true)
                }
            }
        }
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = attachTarget
        if (uri != null && target != null) {
            scope.launch {
                val file = withContext(Dispatchers.IO) {
                    runCatching { readPendingFile(context, uri) }.getOrNull()
                }
                if (file != null) {
                    addFile(target, file)
                    controller.setWorkNotice(null, false)
                } else {
                    controller.setWorkNotice("读取文件失败（或文件超过 50MB），请重试", true)
                }
            }
        }
    }
    val launchCamera: (String) -> Unit = { qid ->
        try {
            val dir = File(context.cacheDir, "work_images").apply { mkdirs() }
            val file = File(dir, "photo_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            cameraUri = uri
            attachTarget = qid
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            controller.setWorkNotice("打开相机失败：${e.message ?: "未知错误"}", true)
        }
    }

    // 简答题语音作答：本地录音（MPEG-4/AAC .m4a），录完读入内存，提交时上传为语音条
    var audioTarget by remember { mutableStateOf<String?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordStartedAt by remember { mutableStateOf(0L) }
    var recordSeconds by remember { mutableStateOf(0) }
    var recordFilePath by remember { mutableStateOf<String?>(null) }
    var pendingAudioTarget by remember { mutableStateOf<String?>(null) }

    fun startAudioRecording(target: String) {
        if (recorder != null) return
        try {
            val dir = File(context.cacheDir, "work_audio").apply { mkdirs() }
            val file = File(dir, "voice_${System.currentTimeMillis()}.m4a")
            val rec = MediaRecorder()
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioEncodingBitRate(64000)
            rec.setAudioSamplingRate(44100)
            rec.setOutputFile(file.absolutePath)
            rec.prepare()
            rec.start()
            recorder = rec
            recordFilePath = file.absolutePath
            recordStartedAt = System.currentTimeMillis()
            recordSeconds = 0
            audioTarget = target
            controller.setWorkNotice(null, false)
        } catch (e: Exception) {
            runCatching { recorder?.reset() }
            runCatching { recorder?.release() }
            recorder = null
            audioTarget = null
            recordFilePath = null
            controller.setWorkNotice("开始录音失败：${e.message ?: "请检查麦克风是否被占用"}", true)
        }
    }

    fun finishAudioRecording(target: String, keep: Boolean) {
        val rec = recorder
        val path = recordFilePath
        val duration = if (recordStartedAt > 0) System.currentTimeMillis() - recordStartedAt else 0L
        recorder = null
        audioTarget = null
        recordFilePath = null
        recordStartedAt = 0L
        recordSeconds = 0
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        if (!keep || path == null) {
            if (path != null) runCatching { File(path).delete() }
            return
        }
        if (duration < 500) {
            runCatching { File(path).delete() }
            controller.setWorkNotice("录音时间太短，已取消", true)
            return
        }
        scope.launch {
            val audio = withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(path)
                    if (!f.exists() || f.length() <= 0) return@runCatching null
                    PendingWorkFile(
                        bytes = f.readBytes(),
                        name = "voice_${System.currentTimeMillis()}.m4a",
                        mime = "audio/mp4",
                        isAudio = true,
                        durationMs = duration,
                    ).also { runCatching { f.delete() } }
                }.getOrNull()
            }
            if (audio != null) {
                addFile(target, audio)
                controller.setWorkNotice(null, false)
            } else {
                controller.setWorkNotice("读取录音失败，请重试", true)
            }
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val target = pendingAudioTarget
        pendingAudioTarget = null
        if (granted && target != null) {
            startAudioRecording(target)
        } else if (!granted) {
            controller.setWorkNotice("未授予录音权限，无法录制语音", true)
        }
    }
    val launchAudio: (String) -> Unit = { qid ->
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startAudioRecording(qid)
        } else {
            pendingAudioTarget = qid
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(audioTarget) {
        if (audioTarget != null) {
            while (true) {
                recordSeconds = ((System.currentTimeMillis() - recordStartedAt) / 1000L).toInt()
                delay(250)
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            recorder = null
            recordFilePath?.let { p -> runCatching { File(p).delete() } }
        }
    }

    val editable = detail != null && (detail.canSubmitText || controller.workEditing) && !controller.workSubmitted
    fun questionAnswered(q: ChaoxingWorkQuestion): Boolean = when (q.typeCode) {
        "0", "1", "3" -> !selected[q.id].isNullOrEmpty()
        "2" -> q.blanks.isNotEmpty() && q.blanks.all { blankValues["${q.id}:$it"].orEmpty().isNotBlank() }
        "4" -> essayTexts[q.id].orEmpty().isNotBlank() ||
            imagesByQuestion[q.id].orEmpty().isNotEmpty() ||
            filesByQuestion[q.id].orEmpty().isNotEmpty()
        else -> false
    }
    val allAnswered = editable && detail != null && detail.questions.isNotEmpty() && detail.questions.all { questionAnswered(it) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
    ) {
        item {
            CampusTopBar(
                title = "作业详情",
                subtitle = listOf(stage.course.name, stage.item.status).filter { it.isNotBlank() }.joinToString(" · "),
                onBack = { controller.back() },
            )
        }
        if (controller.workError != null) {
            item {
                Spacer(modifier = Modifier.height(8.dp))
                CampusCard {
                    Text(
                        text = controller.workError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(onClick = { controller.loadWorkDetail() }) { Text("重试") }
                }
            }
        }
        if (detail == null) {
            if (controller.workLoading || controller.workError == null) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                }
            }
        } else {
            item {
                Spacer(modifier = Modifier.height(8.dp))
                CampusCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = detail.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (detail.status.isNotBlank()) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Pill(
                                text = detail.status,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                    if (detail.summary.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = detail.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (detail.hint.isNotBlank() && !controller.workEditing) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = detail.hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (controller.workModifyAvailable && !controller.workEditing && !controller.workSubmitted) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(onClick = { controller.startModifyWork() }) { Text("修改答案（重新提交）") }
                    }
                }
            }
            if (controller.workEditing && !controller.workSubmitted) {
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    CampusCard {
                        Text(
                            text = "正在修改已提交的答案：重新提交会覆盖此前的作答内容，请确认后再提交。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            if (detail.questions.isNotEmpty()) {
                item { SectionHeader(title = "题目（${detail.questions.size}）") }
                detail.questions.forEachIndexed { pos, q ->
                    item(key = "work-q-$pos-${q.id}") {
                        CampusCard(modifier = Modifier.padding(vertical = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "第 ${q.index + 1} 题 · ${q.typeLabel}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (q.score.isNotBlank()) {
                                    Text(
                                        text = "${q.score} 分",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = q.content,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (editable) {
                                Spacer(modifier = Modifier.height(8.dp))
                                when (q.typeCode) {
                                    "0", "1", "3" -> {
                                        q.options.forEach { opt ->
                                            val picked = selected[q.id].orEmpty().contains(opt.value)
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable(enabled = !controller.workSubmitting) {
                                                        val cur = selected[q.id].orEmpty()
                                                        val next = when {
                                                            q.isMulti -> if (cur.contains(opt.value)) cur - opt.value else cur + opt.value
                                                            else -> setOf(opt.value)
                                                        }
                                                        selected = selected + (q.id to next)
                                                    }
                                                    .padding(vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = if (picked) "●" else "○",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = opt.label + ". " + opt.text,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                                                )
                                            }
                                        }
                                        if (q.isMulti) {
                                            Text(
                                                text = "多选题：可多选，已选 ${selected[q.id].orEmpty().size} 项",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    "2" -> {
                                        q.blanks.forEach { blankNo ->
                                            val key = "${q.id}:$blankNo"
                                            OutlinedTextField(
                                                value = blankValues[key].orEmpty(),
                                                onValueChange = { blankValues = blankValues + (key to it) },
                                                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                                label = { Text("第 $blankNo 空") },
                                                singleLine = true,
                                                enabled = !controller.workSubmitting,
                                            )
                                        }
                                    }
                                    "4" -> {
                                        OutlinedTextField(
                                            value = essayTexts[q.id].orEmpty(),
                                            onValueChange = { essayTexts = essayTexts + (q.id to it) },
                                            modifier = Modifier.fillMaxWidth(),
                                            label = { Text("文字答案（可只上传图片/附件）") },
                                            placeholder = { Text("请输入答案") },
                                            minLines = 4,
                                            enabled = !controller.workSubmitting,
                                        )
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            OutlinedButton(
                                                onClick = { launchCamera(q.id) },
                                                enabled = !controller.workSubmitting,
                                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                                modifier = Modifier.weight(1f),
                                            ) { Text("拍照") }
                                            OutlinedButton(
                                                onClick = {
                                                    attachTarget = q.id
                                                    galleryLauncher.launch("image/*")
                                                },
                                                enabled = !controller.workSubmitting,
                                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                                modifier = Modifier.weight(1f),
                                            ) { Text("相册") }
                                            OutlinedButton(
                                                onClick = {
                                                    attachTarget = q.id
                                                    fileLauncher.launch(arrayOf("*/*"))
                                                },
                                                enabled = !controller.workSubmitting,
                                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                                modifier = Modifier.weight(1f),
                                            ) { Text("文件") }
                                            OutlinedButton(
                                                onClick = { launchAudio(q.id) },
                                                enabled = !controller.workSubmitting && recorder == null,
                                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                                modifier = Modifier.weight(1f),
                                            ) { Text("录音") }
                                        }
                                        if (audioTarget == q.id) {
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = "正在录音 ${recordSeconds}s…",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                TextButton(
                                                    onClick = { finishAudioRecording(q.id, keep = true) },
                                                    enabled = !controller.workSubmitting,
                                                ) { Text("停止并添加") }
                                                TextButton(
                                                    onClick = { finishAudioRecording(q.id, keep = false) },
                                                    enabled = !controller.workSubmitting,
                                                ) { Text("取消") }
                                            }
                                        }
                                        val imgs = imagesByQuestion[q.id].orEmpty()
                                        if (imgs.isNotEmpty()) {
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = "已选 ${imgs.size} 张图片（提交时上传）：",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            imgs.forEachIndexed { idx, image ->
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        text = "图片 ${idx + 1} · ${image.bytes.size / 1024} KB",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    TextButton(
                                                        onClick = {
                                                            imagesByQuestion = imagesByQuestion + (q.id to imgs.filterIndexed { i, _ -> i != idx })
                                                        },
                                                        enabled = !controller.workSubmitting,
                                                    ) { Text("移除") }
                                                }
                                            }
                                        }
                                        val fs = filesByQuestion[q.id].orEmpty()
                                        if (fs.isNotEmpty()) {
                                            val audioCnt = fs.count { it.isAudio }
                                            val attachCnt = fs.size - audioCnt
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = when {
                                                    audioCnt > 0 && attachCnt > 0 -> "已选 $attachCnt 个附件、$audioCnt 条语音（提交时上传）："
                                                    audioCnt > 0 -> "已选 $audioCnt 条语音（提交时上传）："
                                                    else -> "已选 $attachCnt 个附件（提交时上传）："
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            fs.forEachIndexed { idx, file ->
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    val label = if (file.isAudio) {
                                                        "语音 ${idx + 1} · ${file.durationMs / 1000} 秒 · ${formatBytes(file.bytes.size)}"
                                                    } else {
                                                        "${file.name} · ${formatBytes(file.bytes.size)}"
                                                    }
                                                    Text(
                                                        text = label,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.weight(1f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    TextButton(
                                                        onClick = {
                                                            filesByQuestion = filesByQuestion + (q.id to fs.filterIndexed { i, _ -> i != idx })
                                                        },
                                                        enabled = !controller.workSubmitting,
                                                    ) { Text("移除") }
                                                }
                                            }
                                        }
                                    }
                                    else -> Text(
                                        text = "该题型暂不支持本 App 作答，请到官方学习通完成。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (controller.workNotice != null) {
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    CampusCard {
                        Text(
                            text = controller.workNotice.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (controller.workNoticeIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            if (editable) {
                item {
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = { showConfirm = true },
                        enabled = allAnswered && !controller.workSubmitting,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) { Text(if (controller.workSubmitting) "上传并提交中…" else "提交作业") }
                    if (!allAnswered) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "请先完成全部 ${detail.questions.size} 题，按钮才可点击。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                        )
                    }
                }
            }
            item {
                Text(
                    text = "作业数据来自学习通网页端接口（task-list / task-work / doHomeWork / upload-ans），仅本机展示；仅在你点击确认后提交本人答案，不代做、不批量提交。支持单选/多选/判断/填空/简答，简答可拍照、选图、上传文件附件与录制语音。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, start = 4.dp, end = 4.dp),
                )
            }
        }
    }
    if (showConfirm && detail != null) {
        val imageCount = detail.questions.sumOf { imagesByQuestion[it.id].orEmpty().size }
        val allFiles = detail.questions.flatMap { filesByQuestion[it.id].orEmpty() }
        val audioCount = allFiles.count { it.isAudio }
        val fileCount = allFiles.size - audioCount
        AlertDialog(
            onDismissRequest = { if (!controller.workSubmitting) showConfirm = false },
            title = { Text("确认提交作业") },
            text = {
                Text(
                    "共 ${detail.questions.size} 题已填写完整" +
                        (if (imageCount > 0) "，图片 $imageCount 张" else "") +
                        (if (audioCount > 0) "，语音 $audioCount 条" else "") +
                        (if (fileCount > 0) "，附件 $fileCount 个" else "") +
                        "。\n提交后不可撤回，请确认无误后继续。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirm = false
                        val drafts = detail.questions.associate { q ->
                            q.id to when (q.typeCode) {
                                "0", "3" -> WorkDraftAnswer(value = selected[q.id].orEmpty().firstOrNull().orEmpty())
                                "1" -> WorkDraftAnswer(value = selected[q.id].orEmpty().joinToString(""))
                                "2" -> WorkDraftAnswer(blanks = q.blanks.map { blankValues["${q.id}:$it"].orEmpty().trim() })
                                "4" -> WorkDraftAnswer(
                                    value = essayTexts[q.id].orEmpty(),
                                    images = imagesByQuestion[q.id].orEmpty(),
                                    files = filesByQuestion[q.id].orEmpty(),
                                )
                                else -> WorkDraftAnswer()
                            }
                        }
                        controller.submitWork(drafts)
                    },
                    enabled = allAnswered && !controller.workSubmitting,
                ) { Text("确认提交") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }, enabled = !controller.workSubmitting) { Text("取消") }
            },
        )
    }
}

private fun formatBytes(size: Int): String = when {
    size >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", size / 1024.0 / 1024.0)
    size >= 1024 -> "${(size + 1023) / 1024} KB"
    else -> "$size B"
}

/** 读取拍照/相册图片并压缩为最长边 1600px 的 JPEG，避免原图过大上传慢 */
private fun readWorkImage(context: Context, uri: Uri): PendingWorkImage? {
    val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    if (raw.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
    val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
    if (maxSide <= 0) return PendingWorkImage(raw, "jpg", "image/jpeg")
    var sample = 1
    while (maxSide / sample > 1600) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
    val bitmap = if (decoded != null && maxOf(decoded.width, decoded.height) > 1600) {
        val scale = 1600f / maxOf(decoded.width, decoded.height)
        Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true)
    } else {
        decoded
    }
    if (bitmap == null) return PendingWorkImage(raw, "jpg", "image/jpeg")
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
    val bytes = out.toByteArray()
    return if (bytes.isNotEmpty()) PendingWorkImage(bytes, "jpg", "image/jpeg") else PendingWorkImage(raw, "jpg", "image/jpeg")
}

/** 读取通过系统文件选择器选中的附件（上限 50MB） */
private fun readPendingFile(context: Context, uri: Uri): PendingWorkFile? {
    var name = "attachment.bin"
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val n = cursor.getString(idx)
                    if (!n.isNullOrBlank()) name = n
                }
            }
        }
    }
    if (name == "attachment.bin") {
        name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: name
    }
    val mime = context.contentResolver.getType(uri)?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > 50 * 1024 * 1024) return null
            out.write(buf, 0, n)
        }
        out.toByteArray()
    } ?: return null
    if (bytes.isEmpty()) return null
    return PendingWorkFile(bytes = bytes, name = name, mime = mime)
}

@Composable
private fun TimetableScreen(controller: ChaoxingController) {
    val table = controller.timetable
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
    ) {
        item {
            CampusTopBar(
                title = "教务课表",
                subtitle = table?.let { tt ->
                    "${tt.semester} 学期 · 第 ${tt.week} 周" + (if (tt.week == tt.currentWeek) "（本周）" else "") +
                        if (tt.weekRange.isNotBlank()) " · ${tt.weekRange}" else ""
                } ?: "赤峰大学教务（强智）",
                onBack = { controller.back() },
            )
        }
        item {
            Spacer(modifier = Modifier.height(8.dp))
            CampusCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { controller.shiftWeek(-1) },
                        enabled = !controller.timetableLoading && table != null,
                        modifier = Modifier.weight(1f),
                    ) { Text("上一周") }
                    OutlinedButton(
                        onClick = { controller.loadTimetable(table?.currentWeek) },
                        enabled = !controller.timetableLoading && table != null && table.week != table.currentWeek,
                        modifier = Modifier.weight(1f),
                    ) { Text("本周") }
                    OutlinedButton(
                        onClick = { controller.shiftWeek(1) },
                        enabled = !controller.timetableLoading && table != null,
                        modifier = Modifier.weight(1f),
                    ) { Text("下一周") }
                }
            }
        }
        if (controller.timetableError != null) {
            item {
                Spacer(modifier = Modifier.height(8.dp))
                CampusCard {
                    Text(
                        text = controller.timetableError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(onClick = { controller.reloadTimetable() }) { Text("重试") }
                }
            }
        }
        if (controller.timetableLoading && table == null) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
            }
        } else if (table != null) {
            if (controller.timetableLoading) {
                item {
                    Text(
                        text = "正在加载第 ${table.week} 周课表…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
                    )
                }
            }
            val days = (1..7).toList()
            days.forEach { day ->
                val dayLessons = table.lessons
                    .filter { it.weekday == day && it.activeInWeek(table.week) }
                    .sortedBy { it.startPeriod }
                item(key = "day-$day") {
                    TimetableDayHeader(table = table, day = day, count = dayLessons.size)
                }
                if (dayLessons.isEmpty()) {
                    item(key = "empty-$day") {
                        Text(
                            text = "无课",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 6.dp, bottom = 8.dp),
                        )
                    }
                } else {
                    items(dayLessons, key = { "lesson-${it.weekday}-${it.startPeriod}-${it.endPeriod}-${it.name}-${it.courseCode}" }) { lesson ->
                        TimetableLessonCard(table = table, lesson = lesson)
                    }
                }
            }
            item {
                Text(
                    text = "数据来自学校教务系统（cxjw.cfu.edu.cn），仅本机展示；周次范围与调停课以教务系统为准。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp),
                )
            }
        } else if (!controller.timetableLoading && controller.timetableError == null) {
            item {
                CampusCard {
                    Text(
                        text = "暂无课表数据",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun TimetableDayHeader(table: ChaoxingJwTimetable, day: Int, count: Int) {
    val names = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    val dateLabel = remember(table.startDate, day) { weekdayDateLabel(table.startDate, day) }
    val isToday = remember(table.week, table.currentWeek, table.startDate, day) {
        table.week == table.currentWeek && isTodayDate(table.startDate, day)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = names.getOrElse(day - 1) { "周$day" },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (dateLabel.isNotBlank()) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = dateLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (isToday) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "今天",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = if (count > 0) "$count 门" else "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TimetableLessonCard(table: ChaoxingJwTimetable, lesson: ChaoxingJwLesson) {
    val time = table.timeRange(lesson)
    CampusCard(modifier = Modifier.padding(vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = lesson.periodText,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            if (time.isNotBlank()) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = time,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = lesson.name,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = listOf(lesson.teacher, lesson.placeText).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val extra = buildList {
            if (lesson.weeksText.isNotBlank()) add(lesson.weeksText)
            if (lesson.campus.isNotBlank()) add(lesson.campus)
            if (lesson.credits.isNotBlank()) add("${lesson.credits} 学分")
            if (lesson.examType.isNotBlank()) add(lesson.examType)
        }.joinToString(" · ")
        if (extra.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = extra,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 根据周一日期(startDate=yyyy-MM-dd)算 day(1..7) 的 "M.d" 标签 */
private fun weekdayDateLabel(startDate: String, day: Int): String = runCatching {
    val start = java.time.LocalDate.parse(startDate)
    val d = start.plusDays((day - 1).toLong())
    "${d.monthValue}.${d.dayOfMonth}"
}.getOrDefault("")

private fun isTodayDate(startDate: String, day: Int): Boolean = runCatching {
    val start = java.time.LocalDate.parse(startDate)
    start.plusDays((day - 1).toLong()) == java.time.LocalDate.now()
}.getOrDefault(false)

private enum class EveningBlock { NONE, FACE, PHOTO, NON_LOCATION }

private fun eveningBlockOf(check: ChaoxingEveningCheck): EveningBlock = when {
    check.photoStatus == "2" -> EveningBlock.FACE
    check.photoStatus == "1" -> EveningBlock.PHOTO
    check.checkMode.isNotBlank() && check.checkMode != "1" -> EveningBlock.NON_LOCATION
    else -> EveningBlock.NONE
}

private fun startEveningLocate(
    scope: CoroutineScope,
    context: Context,
    controller: ChaoxingController,
) {
    if (controller.eveningLocating) return
    controller.beginEveningLocating()
    scope.launch {
        try {
            when (val result = fetchFreshLocation(context)) {
                is LocationFetchResult.Success -> {
                    val fix = result.fix
                    controller.updateEveningLocation(
                        latitude = fix.latitude,
                        longitude = fix.longitude,
                        address = fix.address,
                        accuracyMeters = fix.accuracyMeters,
                        provider = fix.provider,
                        timeMillis = fix.timeMillis,
                        isCached = fix.isCached,
                    )
                }
                is LocationFetchResult.Failure -> {
                    controller.endEveningLocating()
                    controller.setEveningNotice(result.message, true)
                }
            }
        } finally {
            if (controller.eveningLocating) controller.endEveningLocating()
        }
    }
}

@Composable
private fun EveningCheckScreen(controller: ChaoxingController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val check = controller.eveningCheck
    val location = controller.eveningLocation
    var showConfirm by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.any { it }) {
            startEveningLocate(scope, context, controller)
        } else {
            controller.setEveningNotice("未授予定位权限，无法校验是否在查寝范围内", true)
        }
    }

    fun requestLocate() {
        if (controller.eveningLocating) return
        if (hasLocationPermission(context)) {
            startEveningLocate(scope, context, controller)
        } else {
            locationLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
    }

    fun openOfficial() {
        val opened = openOfficialChaoxing(context)
        controller.setEveningNotice(
            if (opened) null else "无法自动打开官方学习通或浏览器，请手动打开学习通 → 应用中心 → 赤峰大学智慧学工 → 晚点名打卡完成",
            !opened,
        )
    }

    val block = check?.let { eveningBlockOf(it) } ?: EveningBlock.NONE
    val canAutoLocate = check != null && check.inWindow && !check.alreadyChecked && block == EveningBlock.NONE

    // 进入页面（或状态刷新为可打卡）后，若已有定位权限则自动获取一次新鲜定位
    LaunchedEffect(check?.batchId, check?.date, check?.inWindow, check?.alreadyChecked, check?.photoStatus, check?.checkMode) {
        if (canAutoLocate && hasLocationPermission(context) && !controller.eveningLocating) {
            startEveningLocate(scope, context, controller)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
    ) {
        item {
            CampusTopBar(
                title = "晚点名打卡",
                subtitle = "赤峰大学智慧学工 · 查寝定位打卡",
                onBack = { controller.back() },
            )
        }
        if (controller.eveningError != null) {
            item {
                Spacer(modifier = Modifier.height(8.dp))
                CampusCard {
                    Text(
                        text = controller.eveningError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { controller.loadEveningCheck() }) { Text("重试") }
                        OutlinedButton(onClick = { controller.logout() }) { Text("重新登录学习通") }
                    }
                }
            }
        }
        if (controller.eveningNotice != null) {
            item {
                Spacer(modifier = Modifier.height(8.dp))
                CampusCard {
                    Text(
                        text = controller.eveningNotice.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (controller.eveningNoticeIsError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }
        }
        if (check == null) {
            item {
                if (controller.eveningLoading) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                } else {
                    CampusCard(modifier = Modifier.padding(top = 8.dp)) {
                        Text(
                            text = "暂无晚点名状态，点下方按钮刷新。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(onClick = { controller.loadEveningCheck() }) { Text("刷新状态") }
                    }
                }
            }
        } else {
            item {
                Spacer(modifier = Modifier.height(8.dp))
                CampusCard {
                    val statusTitle: String
                    val statusColor: androidx.compose.ui.graphics.Color
                    when {
                        !check.inWindow -> {
                            statusTitle = "未到查寝时间"
                            statusColor = MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        check.alreadyChecked -> {
                            statusTitle = "今日已完成打卡"
                            statusColor = MaterialTheme.colorScheme.primary
                        }
                        block == EveningBlock.FACE -> {
                            statusTitle = "需人脸识别 · 请到官方完成"
                            statusColor = MaterialTheme.colorScheme.error
                        }
                        block == EveningBlock.PHOTO -> {
                            statusTitle = "需拍照上传 · 请到官方完成"
                            statusColor = MaterialTheme.colorScheme.error
                        }
                        block == EveningBlock.NON_LOCATION -> {
                            statusTitle = "非定位打卡 · 请到官方完成"
                            statusColor = MaterialTheme.colorScheme.error
                        }
                        else -> {
                            statusTitle = "可以打卡"
                            statusColor = MaterialTheme.colorScheme.primary
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = statusTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = statusColor,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { controller.loadEveningCheck() },
                            enabled = !controller.eveningLoading,
                        ) { Text(if (controller.eveningLoading) "刷新中…" else "刷新") }
                    }
                    if (!check.inWindow) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = check.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (check.windowText.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "查寝时段：${check.windowText}（每天，仅在该时段内可打卡）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "到点后刷新本页；需要人脸识别或拍照上传时请到官方学习通/智慧学工完成。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (check.alreadyChecked) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = check.resultText.ifBlank { "今日已完成打卡" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (check.resultTime.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "打卡时间：${check.resultTime}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (check.date.isNotBlank()) {
                            Text(
                                text = "查寝日期：${check.date}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.height(4.dp))
                        EveningInfoRow("查寝日期", check.date.ifBlank { "—" })
                        EveningInfoRow("正常签到截止", check.normalEnd.ifBlank { "—" })
                        EveningInfoRow("晚归签到截止", check.lateEnd.ifBlank { "—" })
                        EveningInfoRow(
                            "查寝方式",
                            when (check.checkMode) {
                                "1" -> "定位打卡"
                                "" -> "—"
                                else -> "非定位打卡（${check.checkMode}）"
                            },
                        )
                    }
                }
            }
        }
        if (check != null && check.inWindow && !check.alreadyChecked) {
            item {
                SectionHeader(title = "打卡要求")
            }
            item {
                CampusCard {
                    when (block) {
                        EveningBlock.FACE -> {
                            Text(
                                text = "本次查寝要求人脸识别",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "官方流程为活体人脸采集 + 学籍照片比对，本 App 没有人脸校验能力，也不提供绕过方式。请到官方学习通内完成。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        EveningBlock.PHOTO -> {
                            Text(
                                text = "本次查寝要求拍照上传",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "本 App 不支持上传查寝照片，请到官方学习通（智慧学工 → 晚点名打卡）完成。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        EveningBlock.NON_LOCATION -> {
                            Text(
                                text = "本次查寝方式不是定位打卡（代码 ${check.checkMode}）",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "本 App 只能完成定位打卡，本次请到官方学习通内完成。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        EveningBlock.NONE -> {
                            Text(
                                text = "本次无需拍照/人脸，可直接定位打卡。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (check.photoRules.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "规则：${check.photoRules}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    if (check.ranges.isEmpty()) {
                        Text(
                            text = check.rangeError.ifBlank { "查寝范围：服务器未下发可解析的范围点" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        val hasPolygon = check.ranges.any { it.isPolygon }
                        val allPolygon = check.ranges.all { it.isPolygon }
                        val maxRadius = check.ranges.filter { !it.isPolygon }.maxOfOrNull { it.radius } ?: 0.0
                        val rangeText = buildString {
                            append("查寝范围：${check.ranges.size} 个")
                            when {
                                allPolygon -> append("多边形围栏")
                                hasPolygon -> append("范围（含多边形围栏）")
                                else -> append("定位点")
                            }
                            if (maxRadius > 0.0) append("（半径约 ${formatMeters(maxRadius)} 米）")
                            append("，需在范围内才能打卡")
                        }
                        Text(
                            text = rangeText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (block != EveningBlock.NONE) {
                item {
                    Button(
                        onClick = { openOfficial() },
                        modifier = Modifier.padding(top = 12.dp).fillMaxWidth().height(48.dp),
                    ) { Text("打开官方学习通 / 智慧学工完成") }
                    Text(
                        text = "官方人脸/拍照校验需在官方 App 内完成；若未安装学习通，将用浏览器打开智慧学工移动端。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp, end = 4.dp),
                    )
                }
            } else {
                item {
                    SectionHeader(
                        title = "我的定位",
                        actionText = when {
                            controller.eveningLocating -> "定位中…"
                            location == null -> "获取当前位置"
                            else -> "重新定位"
                        },
                        onAction = { requestLocate() },
                    )
                }
                item {
                    CampusCard {
                        val locating = controller.eveningLocating
                        if (locating) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.width(16.dp).height(16.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "正在获取最新定位…（GPS + 网络定位，最多约 12 秒）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (location == null) {
                            if (!locating) {
                                Text(
                                    text = if (hasLocationPermission(context)) {
                                        "尚未获取定位。将请求一次新鲜的系统定位（GPS + 网络定位），只使用手机真实位置与真实反查地址，不伪造坐标。"
                                    } else {
                                        "尚未授予定位权限。点击右上角「获取当前位置」授权后获取新鲜定位（仅用于校验是否在查寝范围内）。"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            if (locating) Spacer(modifier = Modifier.height(10.dp))
                            EveningLocationDetail(
                                check = check,
                                location = location,
                                relocateEnabled = !locating,
                                onRelocate = { requestLocate() },
                            )
                        }
                    }
                }
                item {
                    val bd09 = location?.let { ChaoxingGeo.wgs84ToBd09(it.latitude, it.longitude) }
                    val inside = bd09 != null && check.ranges.any { ChaoxingGeo.isInsideRange(it, bd09) }
                    val canSubmit = !controller.eveningSubmitting && !controller.eveningLocating &&
                        location != null && check.ranges.isNotEmpty() && inside
                    Button(
                        onClick = { showConfirm = true },
                        enabled = canSubmit,
                        modifier = Modifier.padding(top = 12.dp).fillMaxWidth().height(48.dp),
                    ) { Text(if (controller.eveningSubmitting) "打卡中…" else "确认打卡（本人真实定位）") }
                    val hint = when {
                        controller.eveningLocating -> "正在获取最新定位，拿到定位后再判断是否在查寝范围内。"
                        location == null -> "请先获取当前位置并在查寝范围内，按钮才可点击。"
                        check.ranges.isEmpty() -> check.rangeError.ifBlank { "查寝范围未下发或无法解析，无法校验是否在范围内。" }
                        !inside -> "当前不在查寝范围内，按钮不可点击；可点「重新定位」获取最新高精度定位后再试。"
                        else -> null
                    }
                    if (hint != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp, end = 4.dp),
                        )
                    }
                }
            }
        }
        if (check != null && check.inWindow && check.batchId.isNotBlank()) {
            item {
                TextButton(
                    onClick = { showDiagnostics = !showDiagnostics },
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                ) {
                    Text(if (showDiagnostics) "收起定位诊断" else "展开定位诊断（坐标 / 精度 / 范围点）")
                }
            }
            if (showDiagnostics) {
                item {
                    EveningDiagnosticsCard(check = check, location = location)
                }
            }
        }
        item {
            Text(
                text = "数据来自赤峰大学智慧学工（xgxt.cfu.edu.cn），仅本机展示；定位仅用于本机比对是否在查寝范围内（WGS-84 转 BD-09 对齐官方百度地图坐标），不伪造坐标、不代打；打卡仅在本人确认后提交真实定位与真实反查地址。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, start = 4.dp, end = 4.dp),
            )
        }
    }

    if (showConfirm) {
        val loc = location
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("确认晚点名打卡") },
            text = {
                Text(
                    if (loc != null) {
                        val acc = if (loc.accuracyMeters > 0f) {
                            String.format(Locale.US, "，精度 ±%.0f 米", loc.accuracyMeters)
                        } else {
                            ""
                        }
                        "将使用当前真实定位提交本次查寝打卡：\n${loc.address}\n${String.format(Locale.US, "%.6f, %.6f", loc.latitude, loc.longitude)}$acc\n提交后不可撤回，确定继续？"
                    } else {
                        "尚未获取定位，无法提交。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirm = false
                        controller.submitEveningCheck()
                    },
                    enabled = loc != null && !controller.eveningSubmitting,
                ) { Text("确认打卡") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun EveningLocationDetail(
    check: ChaoxingEveningCheck,
    location: EveningLocation,
    relocateEnabled: Boolean,
    onRelocate: () -> Unit,
) {
    val gcj = ChaoxingGeo.wgs84ToGcj02(location.latitude, location.longitude)
    val bd = ChaoxingGeo.gcj02ToBd09(gcj.lat, gcj.lng)
    Text(
        text = location.address,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(2.dp))
    Text(
        text = String.format(Locale.US, "原始定位（WGS-84）%.6f, %.6f", location.latitude, location.longitude),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(2.dp))
    val accuracyText = if (location.accuracyMeters > 0f) {
        String.format(Locale.US, "±%.0f 米", location.accuracyMeters)
    } else {
        "精度未知"
    }
    val providerText = when (location.provider) {
        LocationManager.GPS_PROVIDER -> "GPS"
        LocationManager.NETWORK_PROVIDER -> "网络定位"
        LocationManager.PASSIVE_PROVIDER -> "被动定位"
        "" -> "来源未知"
        else -> location.provider
    }
    val timeText = if (location.timeMillis > 0L) {
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(location.timeMillis))
    } else {
        "时间未知"
    }
    Text(
        text = "精度 $accuracyText · $providerText · $timeText" +
            if (location.isCached) " · 缓存定位（可能过期）" else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(6.dp))
    if (check.ranges.isEmpty()) {
        Text(
            text = check.rangeError.ifBlank { "无法校验是否在查寝范围内（范围点缺失）" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    } else {
        val inRange = check.ranges.any { ChaoxingGeo.isInsideRange(it, bd) }
        val nearest = check.ranges.minOf { ChaoxingGeo.distanceMeters(bd.lat, bd.lng, it.lat, it.lng) }
        val insideByPolygon = check.ranges.any { it.isPolygon && ChaoxingGeo.isInsideRange(it, bd) }
        Text(
            text = if (inRange) {
                if (insideByPolygon) {
                    "已进入查寝范围（多边形围栏内）"
                } else {
                    String.format(Locale.US, "已进入查寝范围（距最近范围点约 %.0f 米）", nearest)
                }
            } else {
                String.format(Locale.US, "不在查寝范围内（距最近范围点约 %.0f 米）", nearest)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (inRange) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
    val maxRadius = check.ranges.filter { !it.isPolygon }.maxOfOrNull { it.radius } ?: 0.0
    val poorAccuracy = location.accuracyMeters > 0f &&
        (location.accuracyMeters > 50f || (maxRadius > 0.0 && location.accuracyMeters > maxRadius))
    if (poorAccuracy) {
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = String.format(
                Locale.US,
                "当前定位精度较低（±%.0f 米），建议到窗边或开启 GPS / 高精度定位后重试。",
                location.accuracyMeters,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (location.isCached) {
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "当前显示的是系统缓存定位，可能不是你此刻的位置，请点击「重新定位」等待新鲜定位。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (poorAccuracy || location.isCached) {
        Spacer(modifier = Modifier.height(2.dp))
        OutlinedButton(onClick = onRelocate, enabled = relocateEnabled) { Text("重新定位") }
    }
}

@Composable
private fun EveningDiagnosticsCard(
    check: ChaoxingEveningCheck,
    location: EveningLocation?,
) {
    CampusCard {
        Text(
            text = "定位诊断（仅供排查，不会提交到服务器）",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (location == null) {
            EveningDiagRow("系统定位", "未获取")
        } else {
            val gcj = ChaoxingGeo.wgs84ToGcj02(location.latitude, location.longitude)
            val bd = ChaoxingGeo.gcj02ToBd09(gcj.lat, gcj.lng)
            val accuracy = if (location.accuracyMeters > 0f) {
                String.format(Locale.US, "±%.1f 米", location.accuracyMeters)
            } else {
                "未知"
            }
            val time = if (location.timeMillis > 0L) {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date(location.timeMillis))
            } else {
                "未知"
            }
            EveningDiagRow("WGS-84 原始", String.format(Locale.US, "%.6f, %.6f", location.latitude, location.longitude))
            EveningDiagRow("GCJ-02 转换", String.format(Locale.US, "%.6f, %.6f", gcj.lat, gcj.lng))
            EveningDiagRow("BD-09 对齐", String.format(Locale.US, "%.6f, %.6f", bd.lat, bd.lng))
            EveningDiagRow(
                "精度/来源/时间",
                "$accuracy · ${location.provider.ifBlank { "未知" }} · $time" + if (location.isCached) "（缓存）" else "",
            )
            if (check.ranges.isNotEmpty()) {
                val inRange = check.ranges.any { ChaoxingGeo.isInsideRange(it, bd) }
                val nearest = check.ranges.minOf { ChaoxingGeo.distanceMeters(bd.lat, bd.lng, it.lat, it.lng) }
                EveningDiagRow(
                    "范围判定",
                    (if (inRange) "范围内" else "范围外") +
                        String.format(Locale.US, "（距最近点 %.1f 米）", nearest),
                )
            }
        }
        if (check.ranges.isNotEmpty()) {
            check.ranges.forEachIndexed { index, range ->
                val type = if (range.isPolygon) {
                    "多边形 ${range.path.size} 个顶点"
                } else {
                    "圆 半径 ${formatMeters(range.radius)} 米"
                }
                EveningDiagRow(
                    "范围点 ${index + 1}",
                    String.format(Locale.US, "%.6f, %.6f · %s", range.lat, range.lng, type),
                )
            }
        } else if (check.rangeError.isNotBlank()) {
            EveningDiagRow("范围解析", check.rangeError)
        }
        if (check.rangeRaw.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "原始 qdwz（BD-09，字段 lng/lat/range/path）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = check.rangeRaw,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (check.photoRaw.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "原始 pzyq（status/rules/faceThreshold）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = check.photoRaw,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (check.rawRows.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            check.rawRows.forEach { (k, v) -> EveningDiagRow(k, v) }
        }
    }
}

@Composable
private fun EveningDiagRow(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun formatMeters(value: Double): String =
    if (kotlin.math.abs(value - Math.round(value)) < 0.05) {
        String.format(Locale.US, "%.0f", value)
    } else {
        String.format(Locale.US, "%.1f", value)
    }

@Composable
private fun EveningInfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun formatDateTime(millis: Long?): String =
    millis?.let { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(it)) } ?: "--"

private fun formatTimeOnly(millis: Long?): String =
    millis?.let { SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(it)) } ?: "--"
