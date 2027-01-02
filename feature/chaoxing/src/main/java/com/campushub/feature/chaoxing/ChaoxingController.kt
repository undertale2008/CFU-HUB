package com.campushub.feature.chaoxing

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.campushub.core.common.CampusResult
import com.campushub.service.chaoxing.protocol.ChaoxingAccount
import com.campushub.service.chaoxing.protocol.ChaoxingActiveInfo
import com.campushub.service.chaoxing.protocol.ChaoxingActivity
import com.campushub.service.chaoxing.protocol.ChaoxingClient
import com.campushub.service.chaoxing.protocol.ChaoxingCourse
import com.campushub.service.chaoxing.protocol.ChaoxingEveningCheck
import com.campushub.service.chaoxing.protocol.ChaoxingJwTimetable
import com.campushub.service.chaoxing.protocol.ChaoxingNotice
import com.campushub.service.chaoxing.protocol.ChaoxingPreSignStatus
import com.campushub.service.chaoxing.protocol.ChaoxingSignFailureCode
import com.campushub.service.chaoxing.protocol.ChaoxingSignOutcome
import com.campushub.service.chaoxing.protocol.ChaoxingSignRequest
import com.campushub.service.chaoxing.protocol.ChaoxingSignType
import com.campushub.service.chaoxing.protocol.ChaoxingTaskItem
import com.campushub.service.chaoxing.protocol.ChaoxingWorkAnswer
import com.campushub.service.chaoxing.protocol.ChaoxingWorkDetail
import com.campushub.service.chaoxing.protocol.ChaoxingWorkFile
import com.campushub.service.chaoxing.protocol.ChaoxingWorkImage
import com.campushub.service.chaoxing.protocol.ChaoxingSnapshot
import com.campushub.service.chaoxing.protocol.cacheKey
import com.campushub.service.chaoxing.protocol.cacheOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

sealed interface ChaoxingStage {
    data object Boot : ChaoxingStage
    data object Login : ChaoxingStage
    data object Home : ChaoxingStage
    data object Courses : ChaoxingStage
    data object Notices : ChaoxingStage
    data object Timetable : ChaoxingStage
    data object EveningCheck : ChaoxingStage
    data class Work(
        val course: ChaoxingCourse,
        val item: ChaoxingTaskItem,
        val fromHome: Boolean = false,
    ) : ChaoxingStage
    data class Course(
        val course: ChaoxingCourse,
        val loading: Boolean = true,
        val activities: List<ChaoxingActivity> = emptyList(),
        val works: List<ChaoxingTaskItem> = emptyList(),
        val exams: List<ChaoxingTaskItem> = emptyList(),
        val error: String? = null,
        val tasksError: String? = null,
        val examsError: String? = null,
    ) : ChaoxingStage
}

internal data class CourseWork(val course: ChaoxingCourse, val item: ChaoxingTaskItem)

internal val ChaoxingActivity.key get() = "$courseId:$classId:$activeId"

/** 晚点名打卡用的真实定位（系统主动定位得到的 WGS-84 坐标 + 精度/来源/时间 + 反查地址） */
data class EveningLocation(
    val latitude: Double,
    val longitude: Double,
    val address: String,
    /** 水平精度（米）；<= 0 表示系统未给出 */
    val accuracyMeters: Float = 0f,
    val provider: String = "",
    /** 定位时间（Location.time，毫秒时间戳） */
    val timeMillis: Long = 0L,
    /** 无新鲜 fix 时回退到的缓存定位 */
    val isCached: Boolean = false,
)

/** 已选待上传的作业图片（提交时压缩为 JPEG 后上传到学习通） */
data class PendingWorkImage(
    val bytes: ByteArray,
    val ext: String,
    val mime: String,
)

/** 已选待上传的作业文件附件（isAudio=true 表示简答题内录制的语音） */
data class PendingWorkFile(
    val bytes: ByteArray,
    val name: String,
    val mime: String,
    val isAudio: Boolean = false,
    val durationMs: Long = 0,
)

/** 界面上单题的草稿作答（提交时由控制器上传图片/附件并拼装） */
data class WorkDraftAnswer(
    val value: String = "",
    val blanks: List<String> = emptyList(),
    val images: List<PendingWorkImage> = emptyList(),
    val files: List<PendingWorkFile> = emptyList(),
)

data class SignDialogState(
    val activity: ChaoxingActivity,
    val loading: Boolean = true,
    val info: ChaoxingActiveInfo? = null,
    val preStatus: ChaoxingPreSignStatus? = null,
    val code: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val address: String = "",
    val busy: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
    val signed: Boolean = false,
) {
    val signType: ChaoxingSignType
        get() = info?.signType ?: activity.signType
}

/**
 * 学习通界面状态机：登录 → 我的课程 → 课程签到活动 → 本人确认签到。
 * 只做本人账号的只读查询与“点击确认后”的签到；不做后台自动签、批量签或模拟定位。
 */
class ChaoxingController(
    private val client: ChaoxingClient,
    private val scope: CoroutineScope,
) {
    var stage by mutableStateOf<ChaoxingStage>(ChaoxingStage.Boot)
        private set
    var account by mutableStateOf<ChaoxingAccount?>(null)
        private set
    var loginBusy by mutableStateOf(false)
        private set
    var loginError by mutableStateOf<String?>(null)
        private set
    var courses by mutableStateOf<List<ChaoxingCourse>>(emptyList())
        private set
    var coursesLoading by mutableStateOf(false)
        private set
    var coursesError by mutableStateOf<String?>(null)
        private set
    var notices by mutableStateOf<List<ChaoxingNotice>>(emptyList())
        private set
    var noticesLoading by mutableStateOf(false)
        private set
    var noticeDays by mutableStateOf(30)
        private set
    var noticeSyncedAt by mutableStateOf<Long?>(null)
        private set
    var noticesError by mutableStateOf<String?>(null)
        private set
    var dialog by mutableStateOf<SignDialogState?>(null)
        private set

    private val writes = Channel<Unit>(Channel.CONFLATED)
    private fun saveCache() { writes.trySend(Unit) }

    private fun snapshot(owner: String) = ChaoxingSnapshot(
        owner = owner, timetable = timetable, courses = courses, notices = notices,
        noticeDays = noticeDays, noticeSyncedAt = noticeSyncedAt,
        works = homeWorks.groupBy({ it.course.cacheKey }, { it.item }),
        signs = homeSigns, checks = signChecks,
    )

    private fun restoreCache(cache: ChaoxingSnapshot) {
        timetable = cache.timetable?.forToday()
        courses = cache.courses
        homeSigns = cache.signs
        signChecks = cache.checks
        homeWorks = courses.flatMap { course ->
            cache.works[course.cacheKey].orEmpty().map { CourseWork(course, it) }
        }
        notices = cache.notices
        noticeDays = cache.noticeDays
        noticeSyncedAt = cache.noticeSyncedAt
    }

    internal var showingWorks by mutableStateOf(false)
        private set
    internal var homeSigns by mutableStateOf<List<ChaoxingActivity>>(emptyList())
        private set
    internal var homeWorks by mutableStateOf<List<CourseWork>>(emptyList())
        private set
    internal var signChecks by mutableStateOf<Map<String, ChaoxingPreSignStatus>>(emptyMap())
        private set
    private var loadingSigns by mutableStateOf(false)
    private var loadingWorks by mutableStateOf(false)
    private var signErrors by mutableStateOf<Map<String, String>>(emptyMap())
    private var workErrors by mutableStateOf<Map<String, String>>(emptyMap())
    internal val feedLoading get() = if (showingWorks) loadingWorks else loadingSigns
    internal val feedFailures get() = if (showingWorks) workErrors.size else signErrors.size
    private val feedJobs = mutableMapOf<Boolean, Job>()
    private val requests = Semaphore(3)

    internal fun selectFeed(works: Boolean) {
        showingWorks = works
    }

    internal fun refreshSelectedFeed() {
        if (coursesLoading || feedLoading) return
        if (courses.isEmpty() || coursesError != null) loadCourses() else refreshFeed(showingWorks)
    }

    private fun refreshFeed(works: Boolean, targets: List<ChaoxingCourse> = courses) {
        if (feedJobs[works]?.isActive == true || targets.isEmpty()) return
        val generation = sessionGeneration
        if (works) loadingWorks = true else loadingSigns = true
        feedJobs[works] = scope.launch {
            try {
                coroutineScope {
                    targets.forEach { course ->
                        launch {
                            if (works) updateWorks(course, generation) else updateSigns(course, generation)
                        }
                    }
                }
                if (generation == sessionGeneration) saveCache()
            } finally {
                if (generation == sessionGeneration) {
                    if (works) loadingWorks = false else loadingSigns = false
                }
            }
        }
    }

    private suspend fun updateWorks(course: ChaoxingCourse, generation: Int) {
        val result = requests.withPermit { client.fetchWorks(course) }
        if (generation != sessionGeneration) return
        val key = course.cacheKey
        when (result) {
            is CampusResult.Failure -> workErrors += key to result.message
            is CampusResult.Success -> {
                workErrors -= key
                homeWorks = homeWorks.filterNot { it.course.cacheKey == key } +
                    result.data.map { CourseWork(course, it) }
            }
        }
    }

    private suspend fun updateSigns(course: ChaoxingCourse, generation: Int) = coroutineScope {
        val result = requests.withPermit { client.fetchActivities(course) }
        if (generation != sessionGeneration) return@coroutineScope
        val key = course.cacheKey
        when (result) {
            is CampusResult.Failure -> signErrors += key to result.message
            is CampusResult.Success -> {
                signErrors -= key
                homeSigns = homeSigns.filterNot { it.courseId == course.courseId && it.classId == course.classId } +
                    result.data
                for (activity in result.data) {
                    val previous = signChecks[activity.key]
                    if (activity.expiredAt(System.currentTimeMillis()) &&
                        (previous == ChaoxingPreSignStatus.ALREADY_SIGNED || previous == ChaoxingPreSignStatus.EXPIRED)) continue
                    launch {
                        val check = requests.withPermit { client.preSign(activity) }
                        if (generation == sessionGeneration && check is CampusResult.Success && signChecks[activity.key] == previous) {
                            signChecks += activity.key to check.data
                        }
                    }
                }
            }
        }
    }

    /** 课程详情返回目标（来自「我的课程」页时回课程列表，否则回首页） */
    private var courseReturnStage: ChaoxingStage = ChaoxingStage.Home

    // 赤峰大学教务课表
    var timetable by mutableStateOf<ChaoxingJwTimetable?>(null)
        private set
    var timetableLoading by mutableStateOf(false)
        private set
    var timetableError by mutableStateOf<String?>(null)
        private set

    // 作业详情与提交
    var workDetail by mutableStateOf<ChaoxingWorkDetail?>(null)
        private set
    var workLoading by mutableStateOf(false)
        private set
    var workError by mutableStateOf<String?>(null)
        private set
    var workSubmitting by mutableStateOf(false)
        private set
    var workNotice by mutableStateOf<String?>(null)
        private set
    var workNoticeIsError by mutableStateOf(false)
        private set
    var workSubmitted by mutableStateOf(false)
        private set
    var workEditing by mutableStateOf(false)
        private set
    var workModifyAvailable by mutableStateOf(false)
        private set

    // 晚点名打卡（查寝定位）
    var eveningCheck by mutableStateOf<ChaoxingEveningCheck?>(null)
        private set
    var eveningLoading by mutableStateOf(false)
        private set
    var eveningError by mutableStateOf<String?>(null)
        private set
    var eveningSubmitting by mutableStateOf(false)
        private set
    var eveningNotice by mutableStateOf<String?>(null)
        private set
    var eveningNoticeIsError by mutableStateOf(false)
        private set
    var eveningLocation by mutableStateOf<EveningLocation?>(null)
        private set
    var eveningLocating by mutableStateOf(false)
        private set

    /** 账号代次：登录/登出时递增，用于丢弃旧账号在途请求的回调，避免串号与 loading 卡死 */
    private var sessionGeneration = 0

    init {
        scope.launch {
            for (signal in writes) {
                val owner = account?.cacheOwner ?: continue
                try {
                    client.saveSnapshot(snapshot(owner))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 本机存储不可用时，仍保留当前进程内的最近成功数据。
                    android.util.Log.w("Chaoxing", "无法保存学习通缓存")
                }
            }
        }
        scope.launch {
            val generation = sessionGeneration
            val saved = withContext(Dispatchers.IO) {
                runCatching { client.restoreSession() }.getOrNull()
            }
            val cache = saved?.let { runCatching { client.loadSnapshot(it.cacheOwner) }.getOrNull() }
            if (generation != sessionGeneration) return@launch
            if (saved != null) {
                account = saved
                cache?.let(::restoreCache)
                stage = ChaoxingStage.Home
                refreshOnOpen()
            } else {
                stage = ChaoxingStage.Login
            }
        }
    }

    /** 从服务端刷新账号资料（学号/头像等），供“我的”页学习通卡片使用。 */
    fun refreshAccountProfile() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { client.fetchAccount() }.getOrNull()
            } ?: return@launch
            if (result is CampusResult.Success) {
                account = result.data
                if (stage == ChaoxingStage.Boot) stage = ChaoxingStage.Home
            }
        }
    }

    /** 一键登录态检测已经刷新过客户端账号后，把新资料同步到界面状态。 */
    fun syncAccountFromStorage() {
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { client.restoreSession() }.getOrNull()
            }
            if (saved != null) account = saved
        }
    }

    fun login(uname: String, password: String) {
        if (loginBusy) return
        loginError = null
        loginBusy = true
        scope.launch {
            when (val result = client.login(uname, password)) {
                is CampusResult.Success -> {
                    loginBusy = false
                    sessionGeneration++
                    account = result.data
                    stage = ChaoxingStage.Home
                    courses = emptyList()
                    notices = emptyList()
                    coursesLoading = false
                    noticesLoading = false
                    refreshOnOpen()
                }
                is CampusResult.Failure -> {
                    loginBusy = false
                    loginError = result.message
                }
            }
        }
    }

    fun logout(): Job {
        // 同步作废旧账号会话：在途的课程/通知请求回来后不再写入状态
        sessionGeneration++
        feedJobs.values.forEach { it.cancel() }
        feedJobs.clear()
        examsByCourse.clear()
        loadingWorks = false
        loadingSigns = false
        workErrors = emptyMap()
        signErrors = emptyMap()
        account = null
        timetable = null
        timetableLoading = false
        timetableError = null
        courses = emptyList()
        notices = emptyList()
        showingWorks = false
        homeSigns = emptyList()
        homeWorks = emptyList()
        signChecks = emptyMap()
        noticeDays = 30
        noticeSyncedAt = null
        stage = ChaoxingStage.Boot
        coursesLoading = false
        noticesLoading = false
        return scope.launch {
            runCatching { client.logout() }
            coursesError = null
            coursesLoading = false
            noticesError = null
            noticesLoading = false
            dialog = null
            eveningCheck = null
            eveningError = null
            eveningNotice = null
            eveningLocation = null
            workDetail = null
            workError = null
            workNotice = null
            workSubmitted = false
            workEditing = false
            workModifyAvailable = false
            courseReturnStage = ChaoxingStage.Home
            stage = ChaoxingStage.Login
        }
    }

    /** 仅在恢复账号、登录成功和应用重新进入前台时同步。 */
    fun refreshOnOpen() {
        if (account == null) return
        examsByCourse.clear()
        reloadTimetable()
        loadCourses()
        loadNotices()
    }

    fun openCourses() {
        stage = ChaoxingStage.Courses
    }

    fun openNotices() {
        stage = ChaoxingStage.Notices
    }

    fun loadCourses() {
        if (account == null || coursesLoading || loadingWorks || loadingSigns) return
        coursesLoading = true
        coursesError = null
        val generation = sessionGeneration
        scope.launch {
            val result = client.fetchCourses()
            if (generation != sessionGeneration) return@launch // 旧账号/已登出：丢弃回调
            when (result) {
                is CampusResult.Success -> {
                    courses = result.data.distinctBy { it.courseId to it.classId }
                    coursesLoading = false
                    val keys = courses.map { it.cacheKey }.toSet()
                    homeWorks = homeWorks.filter { it.course.cacheKey in keys }
                    homeSigns = homeSigns.filter { "${it.courseId}:${it.classId}" in keys }
                    signChecks = signChecks.filterKeys(homeSigns.map { it.key }.toSet()::contains)
                    workErrors = workErrors.filterKeys(keys::contains)
                    signErrors = signErrors.filterKeys(keys::contains)
                    if (courses.isEmpty()) saveCache()
                    refreshFeed(works = false)
                    refreshFeed(works = true)
                }
                is CampusResult.Failure -> {
                    coursesLoading = false
                    coursesError = result.message
                }
            }
        }
    }

    fun loadNotices(days: Int = noticeDays) {
        if (account == null || noticesLoading) return
        noticesLoading = true
        noticesError = null
        val generation = sessionGeneration
        scope.launch {
            val result = client.fetchNotices(days)
            if (generation != sessionGeneration) return@launch // 旧账号/已登出：丢弃回调
            when (result) {
                is CampusResult.Success -> {
                    noticeDays = days
                    noticeSyncedAt = System.currentTimeMillis()
                    notices = result.data
                    saveCache()
                }
                is CampusResult.Failure -> noticesError = result.message
            }
            noticesLoading = false
        }
    }

    fun openCourse(course: ChaoxingCourse) {
        val origin = stage
        if (origin is ChaoxingStage.Courses || origin is ChaoxingStage.Home) {
            courseReturnStage = origin
        }
        loadActivities(course)
    }

    internal fun courseView(current: ChaoxingStage.Course): ChaoxingStage.Course {
        val course = current.course
        return current.copy(
            activities = homeSigns.filter { it.courseId == course.courseId && it.classId == course.classId },
            works = homeWorks.filter { it.course.cacheKey == course.cacheKey }.map { it.item },
            loading = current.loading || coursesLoading || loadingSigns || loadingWorks,
            error = signErrors[course.cacheKey],
            tasksError = workErrors[course.cacheKey],
        )
    }

    private val examsByCourse = mutableMapOf<String, List<ChaoxingTaskItem>>()

    private fun loadActivities(course: ChaoxingCourse, force: Boolean = false) {
        if (force) {
            refreshFeed(false, listOf(course))
            refreshFeed(true, listOf(course))
        } else {
            examsByCourse[course.cacheKey]?.let {
                stage = ChaoxingStage.Course(course, loading = false, exams = it)
                return
            }
        }
        val pending = ChaoxingStage.Course(course = course, loading = true)
        stage = pending
        scope.launch {
            val examsResult = client.fetchExams(course)
            if (stage !== pending) return@launch
            stage = when (examsResult) {
                is CampusResult.Success -> {
                    examsByCourse[course.cacheKey] = examsResult.data
                    pending.copy(loading = false, exams = examsResult.data)
                }
                is CampusResult.Failure -> pending.copy(loading = false, examsError = examsResult.message)
            }
        }
    }

    fun reloadActivities() {
        val current = stage as? ChaoxingStage.Course ?: return
        if (current.loading) return
        loadActivities(current.course, force = true)
    }

    fun back() {
        when (val current = stage) {
            is ChaoxingStage.Work -> {
                if (workSubmitting) return
                workLoading = false
                if (workSubmitted) refreshFeed(true, listOf(current.course))
                if (current.fromHome) {
                    stage = ChaoxingStage.Home
                } else openCourse(current.course)
            }
            is ChaoxingStage.Course -> stage = courseReturnStage
            ChaoxingStage.Courses,
            ChaoxingStage.Notices,
            ChaoxingStage.Timetable,
            ChaoxingStage.EveningCheck -> {
                stage = ChaoxingStage.Home
            }
            else -> Unit
        }
    }

    // ---- 作业详情与本人提交 ----

    fun openWork(course: ChaoxingCourse, item: ChaoxingTaskItem) {
        stage = ChaoxingStage.Work(course, item, fromHome = stage == ChaoxingStage.Home)
        workDetail = null
        workError = null
        workNotice = null
        workNoticeIsError = false
        workSubmitted = false
        workEditing = false
        workModifyAvailable = false
        loadWorkDetail()
    }

    fun loadWorkDetail() {
        val current = stage as? ChaoxingStage.Work ?: return
        if (workLoading) return
        workLoading = true
        workError = null
        scope.launch {
            val result = try {
                client.fetchWorkDetail(current.course, current.item)
            } catch (e: Exception) {
                CampusResult.Failure("获取作业详情失败：${e.message ?: e::class.java.simpleName}", e)
            }
            val still = stage as? ChaoxingStage.Work
            if (still !== current) return@launch
            if (still != null) {
                when (result) {
                    is CampusResult.Success -> {
                        val data = result.data
                        val status = current.item.status
                        val pending = status.isBlank() || status == "未交" || status == "未提交"
                        workEditing = false
                        workModifyAvailable = data.canSubmitText && !pending
                        workDetail = if (data.canSubmitText && !pending) {
                            data.copy(
                                canSubmitText = false,
                                hint = "该作业状态为「$status」，当前仅查看题目；如需修改答案可点下方「修改答案」。",
                            )
                        } else {
                            data
                        }
                    }
                    is CampusResult.Failure -> workError = result.message
                }
            }
            workLoading = false
        }
    }

    fun startModifyWork() {
        if (!workModifyAvailable || workSubmitting) return
        workEditing = true
        workNotice = null
        workNoticeIsError = false
    }

    fun setWorkNotice(message: String?, isError: Boolean) {
        workNotice = message
        workNoticeIsError = isError
    }

    /** 提交本人作业（仅本人确认后调用；支持全题型 + 图片/附件上传） */
    fun submitWork(answers: Map<String, WorkDraftAnswer>) {
        val current = stage as? ChaoxingStage.Work ?: return
        val detail = workDetail ?: return
        if (workSubmitting) return
        if (!detail.canSubmitText && !workEditing) {
            workNotice = detail.hint.ifBlank { "该作业当前不可提交" }
            workNoticeIsError = true
            return
        }
        workSubmitting = true
        workNotice = null
        workNoticeIsError = false
        scope.launch {
            val prepared = mutableListOf<ChaoxingWorkAnswer>()
            for (q in detail.questions) {
                val draft = answers[q.id]
                if (draft == null) {
                    workNotice = "第 ${q.index + 1} 题尚未作答"
                    workNoticeIsError = true
                    workSubmitting = false
                    return@launch
                }
                val uploadedImages = mutableListOf<com.campushub.service.chaoxing.protocol.ChaoxingWorkImage>()
                for ((idx, image) in draft.images.withIndex()) {
                    val up = try {
                        client.uploadWorkImage(detail, image.bytes, image.ext, image.mime)
                    } catch (e: Exception) {
                        CampusResult.Failure("第 ${idx + 1} 张图片上传失败：${e.message ?: e::class.java.simpleName}", e)
                    }
                    if (up is CampusResult.Failure) {
                        workNotice = "第 ${q.index + 1} 题：${up.message}"
                        workNoticeIsError = true
                        workSubmitting = false
                        return@launch
                    }
                    uploadedImages += (up as CampusResult.Success).data
                }
                val uploadedFiles = mutableListOf<ChaoxingWorkFile>()
                for (file in draft.files) {
                    val up = try {
                        if (file.isAudio) {
                            client.uploadWorkAudio(detail, file.bytes, file.name, file.mime)
                        } else {
                            client.uploadWorkAttachment(detail, file.bytes, file.name, file.mime)
                        }
                    } catch (e: Exception) {
                        CampusResult.Failure("附件 ${file.name} 上传失败：${e.message ?: e::class.java.simpleName}", e)
                    }
                    if (up is CampusResult.Failure) {
                        workNotice = "第 ${q.index + 1} 题：${up.message}"
                        workNoticeIsError = true
                        workSubmitting = false
                        return@launch
                    }
                    uploadedFiles += (up as CampusResult.Success).data
                }
                prepared += ChaoxingWorkAnswer(
                    questionId = q.id,
                    value = draft.value,
                    blanks = draft.blanks,
                    images = uploadedImages,
                    files = uploadedFiles,
                )
            }
            val submittable = if (detail.canSubmitText) detail else detail.copy(canSubmitText = true, hint = "")
            val result = try {
                client.submitWork(current.course, submittable, prepared)
            } catch (e: Exception) {
                CampusResult.Failure("提交失败：${e.message ?: e::class.java.simpleName}", e)
            }
            when (result) {
                is CampusResult.Success -> {
                    workNotice = result.data
                    workNoticeIsError = false
                    workSubmitted = true
                    workEditing = false
                    workModifyAvailable = false
                }
                is CampusResult.Failure -> {
                    workNotice = result.message
                    workNoticeIsError = true
                }
            }
            workSubmitting = false
        }
    }

    // ---- 教务课表 ----

    /** 打开课表页：首次进入加载当前周 */
    fun openTimetable() {
        stage = ChaoxingStage.Timetable
    }

    /** 切周复用整学期课表，不重新发起教务登录和课表请求。 */
    fun loadTimetable(week: Int?) {
        val table = timetable ?: return
        timetable = table.forWeek(week ?: table.currentWeek)
    }

    fun reloadTimetable() {
        if (account == null || timetableLoading) return
        val generation = sessionGeneration
        timetableLoading = true
        timetableError = null
        scope.launch {
            val result = client.fetchJwTimetable()
            if (generation != sessionGeneration) return@launch
            when (result) {
                is CampusResult.Success -> {
                    val old = timetable
                    timetable = if (old != null && old.semester == result.data.semester && old.week != old.currentWeek)
                        result.data.forWeek(old.week) else result.data
                    saveCache()
                }
                is CampusResult.Failure -> timetableError = result.message
            }
            timetableLoading = false
        }
    }

    /** 上一周 / 下一周切换（按学校返回的周次列表边界收敛） */
    fun shiftWeek(delta: Int) {
        val current = timetable ?: return
        val weeks = current.weeks.map { it.week }
        val target = if (weeks.isEmpty()) {
            current.week + delta
        } else {
            val idx = weeks.indexOf(current.week).let { if (it < 0) weeks.indexOfFirst { w -> w >= current.week } else it }
            weeks.getOrNull((idx + delta).coerceIn(0, weeks.lastIndex)) ?: return
        }
        if (target == current.week) return
        loadTimetable(target)
    }

    // ---- 晚点名打卡（智慧学工 · 查寝定位打卡） ----

    fun openEveningCheck() {
        stage = ChaoxingStage.EveningCheck
        eveningNotice = null
        eveningLocating = false
        loadEveningCheck()
    }

    fun loadEveningCheck() {
        if (eveningLoading) return
        eveningLoading = true
        eveningError = null
        scope.launch {
            when (val result = client.fetchEveningCheck()) {
                is CampusResult.Success -> eveningCheck = result.data
                is CampusResult.Failure -> eveningError = result.message
            }
            eveningLoading = false
        }
    }

    fun beginEveningLocating() {
        eveningLocating = true
        eveningNotice = null
    }

    fun endEveningLocating() {
        eveningLocating = false
    }

    fun updateEveningLocation(
        latitude: Double,
        longitude: Double,
        address: String,
        accuracyMeters: Float = 0f,
        provider: String = "",
        timeMillis: Long = 0L,
        isCached: Boolean = false,
    ) {
        eveningLocation = EveningLocation(
            latitude = latitude,
            longitude = longitude,
            address = address,
            accuracyMeters = accuracyMeters,
            provider = provider,
            timeMillis = timeMillis,
            isCached = isCached,
        )
        eveningNotice = null
        eveningLocating = false
    }

    fun setEveningNotice(message: String?, isError: Boolean) {
        eveningNotice = message
        eveningNoticeIsError = isError
    }

    /** 本人确认后提交晚点名打卡（仅使用系统真实定位；是否在范围内由客户端与服务端双重校验） */
    fun submitEveningCheck() {
        if (eveningSubmitting) return
        val location = eveningLocation ?: run {
            setEveningNotice("请先获取当前位置，确认在查寝范围内后再打卡", true)
            return
        }
        eveningSubmitting = true
        eveningNotice = null
        scope.launch {
            when (val result = client.submitEveningCheck(location.latitude, location.longitude, location.address)) {
                is CampusResult.Success -> {
                    eveningNotice = result.data
                    eveningNoticeIsError = false
                    eveningLoading = false
                    when (val refreshed = client.fetchEveningCheck()) {
                        is CampusResult.Success -> eveningCheck = refreshed.data
                        is CampusResult.Failure -> eveningError = refreshed.message
                    }
                }
                is CampusResult.Failure -> {
                    eveningNotice = result.message
                    eveningNoticeIsError = true
                }
            }
            eveningSubmitting = false
        }
    }

    fun openSign(activity: ChaoxingActivity) {
        val pending = SignDialogState(activity = activity)
        dialog = pending
        scope.launch {
            val infoResult = client.fetchActiveInfo(activity.activeId)
            if (dialog !== pending) return@launch
            val preResult = client.preSign(activity)
            val current = dialog ?: return@launch
            if (current !== pending) return@launch
            if (preResult is CampusResult.Success && signChecks[activity.key] != preResult.data) {
                signChecks += activity.key to preResult.data
                saveCache()
            }
            val errors = listOfNotNull(
                (infoResult as? CampusResult.Failure)?.message,
                (preResult as? CampusResult.Failure)?.message,
            )
            dialog = current.copy(
                loading = false,
                info = (infoResult as? CampusResult.Success)?.data,
                preStatus = (preResult as? CampusResult.Success)?.data,
                message = errors.firstOrNull { it.isNotBlank() },
                messageIsError = errors.isNotEmpty(),
            )
        }
    }

    fun dismissDialog() {
        dialog = null
    }

    fun updateDialog(transform: (SignDialogState) -> SignDialogState) {
        dialog = dialog?.let(transform)
    }

    fun confirmSign() {
        val current = dialog ?: return
        if (current.busy || current.signed || current.loading) return
        if (current.preStatus != ChaoxingPreSignStatus.READY) return
        val type = current.signType
        if ((type == ChaoxingSignType.GESTURE || type == ChaoxingSignType.PASSWORD) && current.code.isBlank()) return
        if (type == ChaoxingSignType.LOCATION && (current.latitude == null || current.longitude == null)) return
        if (type == ChaoxingSignType.QR_CODE) return
        val request = ChaoxingSignRequest(
            activeId = current.activity.activeId,
            courseId = current.activity.courseId,
            classId = current.activity.classId,
            signType = type,
            signCode = current.code.trim().takeIf { it.isNotEmpty() && (type == ChaoxingSignType.GESTURE || type == ChaoxingSignType.PASSWORD) },
            latitude = current.latitude,
            longitude = current.longitude,
            address = current.address.takeIf { it.isNotBlank() },
        )
        dialog = current.copy(busy = true, message = null, messageIsError = false)
        scope.launch {
            if (type == ChaoxingSignType.GESTURE || type == ChaoxingSignType.PASSWORD) {
                val check = client.checkSignCode(current.activity.activeId, current.code.trim())
                if (check is CampusResult.Success && !check.data) {
                    dialog = dialog?.copy(
                        busy = false,
                        message = "签到码不正确，请核对老师给出的签到码",
                        messageIsError = true,
                    )
                    return@launch
                }
            }
            dialog = when (val result = client.sign(request)) {
                is CampusResult.Failure -> dialog?.copy(busy = false, message = result.message, messageIsError = true)
                is CampusResult.Success -> when (val outcome = result.data) {
                    ChaoxingSignOutcome.Signed -> dialog?.copy(
                        busy = false,
                        signed = true,
                        message = "签到成功",
                        messageIsError = false,
                    )
                    ChaoxingSignOutcome.NeedsCaptcha -> dialog?.copy(
                        busy = false,
                        message = "老师开启了安全验证，请按提示在官方客户端完成本次签到",
                        messageIsError = true,
                    )
                    is ChaoxingSignOutcome.Failed -> dialog?.copy(
                        busy = false,
                        signed = outcome.code == ChaoxingSignFailureCode.ALREADY_SIGNED,
                        message = outcome.message,
                        messageIsError = outcome.code != ChaoxingSignFailureCode.ALREADY_SIGNED,
                    )
                }
            }
            if (dialog?.signed == true) {
                signChecks += current.activity.key to ChaoxingPreSignStatus.ALREADY_SIGNED
                saveCache()
                // 成功后静默刷新当前课程活动列表
                val currentStage = stage as? ChaoxingStage.Course
                if (currentStage != null) reloadActivities()
            }
        }
    }

    fun updateLocation(latitude: Double, longitude: Double, address: String) {
        dialog = dialog?.copy(latitude = latitude, longitude = longitude, address = address)
    }
}
