package com.campushub.service.chaoxing.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.time.LocalDateTime
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/**
 * 学习通响应解析（纯函数，可单测）。
 * 字段与判定规则移植自 SuperXD `chaoxing_activity.dart` / `chaoxing_signer.dart` / `chaoxing_lessons.dart`。
 */
internal object ChaoxingParsing {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val primaryAttendPattern = Regex(""""primaryAttend"\s*:\s*\{[^{}]*?"status"\s*:\s*(\d+)""")
    private val signStatusPattern = Regex("""signstatus\s*=\s*(\d+)""")
    private val teacherDistancePattern = Regex("""距教师指定签到地点\s*(\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)\s*米""")
    private val signedStatuses = setOf(1, 2, 3, 9)

    fun parseObject(body: String): JsonObject? = try {
        json.parseToJsonElement(body).jsonObject
    } catch (_: Exception) {
        null
    }

    /** 账号资料里的学号：优先显式学号字段，否则用学习通登录名 uname/loginName。 */
    fun parseAccountStudentNo(info: JsonObject): String =
        listOf("studentNo", "stuNo", "studentno", "xh", "uname", "loginName")
            .firstNotNullOfOrNull { key -> info.str(key)?.takeIf { it.isNotBlank() } }
            .orEmpty()

    /** 活动列表：`{data:{activeList:[...], ext:...}}` 或 `{activeList:[...]}` */
    fun parseActivities(body: String, courseId: String, classId: String, courseName: String): List<ChaoxingActivity>? {
        val root = parseObject(body) ?: return null
        val data = root.obj("data") ?: root
        val list = data.arr("activeList") ?: return null
        val ext = extText(data["ext"])
        val result = mutableListOf<ChaoxingActivity>()
        list.forEach { element ->
            val item = element as? JsonObject ?: return@forEach
            val type = item.int("type")
            if (type != 2 && type != 74) return@forEach
            val activeId = item.str("id")?.takeIf { it.isNotBlank() && it != "0" } ?: return@forEach
            val signType = ChaoxingSignType.fromCode(item.str("otherId"))
            val title = normalizeActivityTitle(item.str("nameOne"))
            val start = timestamp(item["startTime"] ?: item["starttime"])
            val end = timestamp(item["endTime"] ?: item["endtime"])
            result += ChaoxingActivity(
                activeId = activeId,
                courseId = courseId,
                classId = classId,
                courseName = courseName,
                title = title,
                signType = signType,
                startTime = start,
                endTime = end,
                status = item.int("status"),
                userStatus = item.int("userStatus"),
                ext = ext,
            )
        }
        return result.sortedByDescending { it.startTime ?: 0L }
    }

    fun parseActiveInfo(body: String): ChaoxingActiveInfo? {
        val root = parseObject(body) ?: return null
        val data = root.obj("data") ?: root
        val lat = data.double("locationLatitude")
        val lon = data.double("locationLongitude")
        val usable = lat != null && lon != null && lat in 17.0..54.0 && lon in 73.0..136.0
        val signInId = data.int("signInId")
        val signOutId = data.int("signOutId")
        return ChaoxingActiveInfo(
            signType = ChaoxingSignType.fromCode(data.str("otherId")).takeIf { it != ChaoxingSignType.UNKNOWN },
            title = data.str("nameOne").orEmpty(),
            classId = data.str("clazzid").orEmpty(),
            courseId = data.str("courseId").orEmpty(),
            startTime = timestamp(data["starttime"] ?: data["startTime"]),
            endTime = timestamp(data["endTime"] ?: data["endtime"]),
            needCaptcha = data.int("ifNeedVCode") == 1,
            needFace = data.int("openCheckFaceFlag") == 1 || signInId != 0 || signOutId != 0,
            needLocation = data.int("ifopenAddress") == 1,
            needPhoto = data.int("ifphoto") == 1,
            refreshQrCode = data.int("ifrefreshewm") == 1,
            locationRange = data.int("locationRange"),
            locationLatitude = if (usable) lat else null,
            locationLongitude = if (usable) lon else null,
            signCodeLength = data.int("numberCount"),
        )
    }

    /** preSign 返回 HTML 页面，从页面文案 / 内嵌字段判断签到状态 */
    fun parsePreSignStatus(html: String): ChaoxingPreSignStatus? {
        if (html.contains("校验失败，未查询到活动数据")) return ChaoxingPreSignStatus.NO_PERMISSION
        val matched = primaryAttendPattern.find(html) ?: signStatusPattern.find(html)
        val status = matched?.groupValues?.getOrNull(1)?.toIntOrNull()
        return when {
            status != null && status in signedStatuses -> ChaoxingPreSignStatus.ALREADY_SIGNED
            html.contains("下次早点哦") -> ChaoxingPreSignStatus.EXPIRED
            status == 0 || html.contains("立即签到") -> ChaoxingPreSignStatus.READY
            else -> null
        }
    }

    /** stuSignajax 返回纯文本，按前缀分支（规则同 SuperXD `chaoxingSignOutcome`） */
    fun parseSignOutcome(body: String): ChaoxingSignOutcome {
        val text = body.trim()
        return when {
            text == "签到环境异常，请重新进入签到页" ->
                ChaoxingSignOutcome.Failed(text, ChaoxingSignFailureCode.ENVIRONMENT)
            text.contains("同一设备不允许重复签到") ->
                ChaoxingSignOutcome.Failed(text, ChaoxingSignFailureCode.DUPLICATE_DEVICE)
            text.startsWith("faceFail_") -> {
                val code = text.removePrefix("faceFail_").toIntOrNull()
                ChaoxingSignOutcome.Failed(
                    if (code == 2) "活体检测失败" else "未通过人脸校验",
                    ChaoxingSignFailureCode.FACE_REQUIRED,
                )
            }
            text == "fail-need-qrcode" ->
                ChaoxingSignOutcome.Failed("请重新扫描老师展示的二维码", ChaoxingSignFailureCode.QR_EXPIRED)
            text.startsWith("[face]") ->
                ChaoxingSignOutcome.Failed("人脸识别未通过", ChaoxingSignFailureCode.FACE_REQUIRED)
            text == "success2" ->
                ChaoxingSignOutcome.Failed("迟到或签到已结束", ChaoxingSignFailureCode.EXPIRED)
            text == "签到失败，请重新扫描。" ->
                ChaoxingSignOutcome.Failed("二维码已过期，请重新扫码", ChaoxingSignFailureCode.QR_EXPIRED)
            text.startsWith("checkFace_") ->
                ChaoxingSignOutcome.Failed("人脸校验未完成，请在官方客户端完成人脸签到", ChaoxingSignFailureCode.FACE_REQUIRED)
            text.startsWith("errorLocation") || text.contains("不在可签到范围内") -> {
                val distance = if (text.startsWith("errorLocation")) {
                    text.removePrefix("errorLocation").trimStart('_').substringBefore("_").trim()
                        .takeIf { it.isNotEmpty() }
                } else {
                    teacherDistancePattern.find(text)?.groupValues?.getOrNull(1)
                }
                val message = if (distance == null) "位置不在签到范围内" else "位置不在签到范围内，距离签到点约 $distance 米"
                ChaoxingSignOutcome.Failed(message, ChaoxingSignFailureCode.WRONG_POSITION)
            }
            text == "您已签到过了" ->
                ChaoxingSignOutcome.Failed("已经签到过了", ChaoxingSignFailureCode.ALREADY_SIGNED)
            text == "validate" || text.startsWith("validate_") -> ChaoxingSignOutcome.NeedsCaptcha
            text == "success" -> ChaoxingSignOutcome.Signed
            else -> ChaoxingSignOutcome.Failed(
                text.ifEmpty { "签到失败，请稍后重试" },
                ChaoxingSignFailureCode.SERVER,
            )
        }
    }

    fun parseCheckSignCode(body: String): Boolean = parseObject(body)?.str("result") == "1"

    /** kb.chaoxing.com/pc/curriculum/getMyLessons */
    fun parseLessons(body: String): ChaoxingLessonTable? {
        val root = parseObject(body) ?: return null
        val data = root.obj("data") ?: return null
        val curriculum = data.obj("curriculum") ?: return null
        val lessonArray = data.arr("lessonArray") ?: return null
        val times = curriculum.arr("lessonTimeConfigArray") ?: return null
        val sectionTimes = times.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }

        fun minuteOf(section: Int, start: Boolean): Int? {
            val slot = sectionTimes.getOrNull(section - 1) ?: return null
            val parts = slot.split('-')
            if (parts.size != 2) return null
            return clockMinutes(if (start) parts[0] else parts[1])
        }

        val firstWeek = curriculum.long("firstWeekDate")?.takeIf { it > 0 }
        val lessons = mutableListOf<ChaoxingLesson>()
        lessonArray.forEach { element ->
            val item = element as? JsonObject ?: return@forEach
            val name = item.str("name")?.trim().orEmpty()
            val day = item.int("dayOfWeek")
            val begin = item.int("beginNumber")
            if (name.isEmpty() || day !in 1..7 || begin <= 0) return@forEach
            val length = item.int("length").takeIf { it > 0 } ?: 1
            val startMinute = minuteOf(begin, start = true) ?: return@forEach
            val endMinute = minuteOf(begin + length - 1, start = false) ?: return@forEach
            val weeks = item.str("weeks").orEmpty().split(',')
                .mapNotNull { it.trim().toIntOrNull() }.toSet()
            lessons += ChaoxingLesson(
                courseId = item.str("courseId").orEmpty(),
                classId = item.str("classId").orEmpty(),
                courseName = name,
                dayOfWeek = day,
                startMinute = startMinute,
                endMinute = endMinute,
                weeks = weeks,
                teacher = item.str("teacherName").orEmpty(),
                location = item.str("location").orEmpty(),
            )
        }
        return ChaoxingLessonTable(lessons = lessons, firstWeekMillis = firstWeek)
    }

    /** 活动名多为日期串（如 "12.20"）或为空，统一显示为“课堂签到”，类型由标签展示 */
    fun normalizeActivityTitle(nameOne: String?): String {
        val name = nameOne?.trim().orEmpty()
        if (name.isEmpty() || dateLike.matches(name)) return "课堂签到"
        return name
    }

    private val dateLike = Regex("^\\d{1,2}\\s*[.\\-/月]\\s*\\d{1,2}\\s*日?$")


    private const val WORK_DATE = """\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?[ T]\d{1,2}:\d{2}(?::\d{2})?"""
    private val workFormat = DateTimeFormatter.ofPattern("uuuu-M-d H:mm[:ss]").withResolverStyle(ResolverStyle.STRICT)
    private val workRange = Regex("""($WORK_DATE)\s*(?:至|到|[-~～—–])\s*($WORK_DATE)""")

    private val campusZone = ZoneId.of("Asia/Shanghai")
    private val shortDate = Regex("""(\d{1,2}-\d{1,2} \d{1,2}:\d{2}(?::\d{2})?)""")

    // 移动端 tmTimeNew 省略年份。取离查询时刻最近的学期，并保留跨年区间。
    private fun shortWorkTime(text: String, label: String, anchor: Long): Long? {
        val value = Regex("""(?:$label)\s*[:：]?\s*${shortDate.pattern}""").find(text)?.groupValues?.get(1)
            ?: return null
        val year = Instant.ofEpochMilli(anchor).atZone(campusZone).year
        return (year - 1..year + 1).mapNotNull { timestamp(JsonPrimitive("$it-$value")) }
            .minByOrNull { kotlin.math.abs(it - anchor) }
    }

    private fun workTimes(html: String, now: Long = System.currentTimeMillis()): Pair<Long?, Long?> {
        val text = stripTags(html)
        val range = workRange.find(text)?.groupValues
        fun read(keys: String, label: String, index: Int): Long? {
            val attribute = Regex("""(?i)\b(?:data-)?(?:$keys)\s*=\s*["']($WORK_DATE|\d{10,13})["']""")
                .find(html)?.groupValues?.get(1)
            val value = attribute ?: Regex("""(?:$label)\s*[:：]?\s*($WORK_DATE)""").find(text)?.groupValues?.get(1)
                ?: range?.get(index) ?: return null
            return timestamp(JsonPrimitive(value))
        }
        val startLabels = "开始时间|开放时间|开始答题时间"
        val endLabels = "截止时间|结束时间|提交截止|截止"
        val fullStart = read("start-?time|begin-?time", startLabels, 1)
        val fullEnd = read("end-?time|deadline", endLabels, 2)
        val start = fullStart ?: shortWorkTime(text, startLabels, fullEnd ?: now)
        val end = fullEnd ?: shortWorkTime(text, endLabels, start ?: now)
        return start to end
    }

    /** 作业 / 考试列表页：li onclick="goTask(this)" data="详情URL" data1="id"，内嵌 <p>标题</p><span>状态</span> */
    fun parseTaskItems(html: String): List<ChaoxingTaskItem> {
        val result = mutableListOf<ChaoxingTaskItem>()
        val itemPattern = Regex("""<li[^>]*onclick="goTask\(this\);"[^>]*>.*?</li>""", RegexOption.DOT_MATCHES_ALL)
        val dataPattern = Regex("data=\"([^\"]+)\"")
        val idPattern = Regex("""(?:taskrefId=|data1=")(\d+)""")
        val titlePattern = Regex("""<p[^>]*>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
        val statusPattern = Regex("""<span[^>]*>(.*?)</span>""", RegexOption.DOT_MATCHES_ALL)
        itemPattern.findAll(html).forEach { match ->
            val block = match.value
            val url = dataPattern.find(block)?.groupValues?.getOrNull(1)?.let(::unescapeHtml) ?: return@forEach
            val title = titlePattern.find(block)?.groupValues?.getOrNull(1)?.let { stripTags(it) }.orEmpty()
            if (title.isBlank()) return@forEach
            val status = statusPattern.find(block)?.groupValues?.getOrNull(1)?.let { stripTags(it) }.orEmpty()
            val id = Regex("""taskrefId=(\d+)""").find(url)?.groupValues?.getOrNull(1)
                ?: idPattern.find(block)?.groupValues?.getOrNull(1)
                ?: url.hashCode().toString()
            val (start, end) = workTimes(block)
            result += ChaoxingTaskItem(id, title, status, url, start, end)
        }
        return result
    }

    data class NoticePage(val items: List<ChaoxingNotice>, val next: Pair<String, String>?)

    fun parseNotices(body: String) = parseNoticePage(body)?.items

    /** 只有明确的空数组或末页元数据可以表示空箱，错误和未知响应交给上层提示。 */
    fun parseNoticePage(body: String): NoticePage? {
        val root = parseObject(body) ?: return null
        if ("result" in root && root.str("result") !in setOf("1", "true")) return null
        if (root.str("success") in setOf("0", "false")) return null
        val data = root.obj("data") ?: root
        val last = data.str("lastPage")
        val next = if (last == "0" || last == "false") {
            val offset = (data.str("lastValue") ?: data.str("offsetValue"))?.takeIf { it.isNotBlank() } ?: return null
            offset to (data.str("lastAuxValue") ?: data.str("offsetAuxValue")).orEmpty()
        } else null
        val list = root.arr("data") ?: data.arr("list") ?: data.arr("noticeList")
            ?: data.arr("data") ?: data.arr("items") ?: data.arr("records")
            ?: return if (last in setOf("1", "true") && data.keys.all {
                    it in setOf("lastValue", "lastAuxValue", "offsetAuxValue", "offsetValue", "lastPage", "pageSize", "total")
                } && data.int("total") == 0
            ) NoticePage(emptyList(), null) else null
        val notices = list.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val obj = row.obj("notice") ?: row
            val title = obj.str("title") ?: obj.str("name") ?: obj.str("subject") ?: obj.str("noticeTitle")
            val content = listOf("content", "summary", "text", "noticeContent", "rtf_content")
                .firstNotNullOfOrNull { obj.str(it)?.takeIf(String::isNotBlank) }
            if (title.isNullOrBlank() && content.isNullOrBlank()) return@mapNotNull null
            val time = listOf("sendTime", "insertTime", "createTime", "time", "lastTime", "updateTime")
                .firstNotNullOfOrNull { timestamp(obj[it]) }
            val id = listOf("noticeId", "id", "msgId", "uuid").firstNotNullOfOrNull {
                obj.str(it)?.takeIf { value -> value.isNotBlank() && value != "0" }
            } ?: row.str("id") ?: "local:$time:${title.hashCode()}:${content.hashCode()}"
            val unread = (obj.str("isread") ?: obj.str("isRead")) in setOf("0", "false")
            val window = if (title?.startsWith("作业") == true) noticeWindow(obj, content.orEmpty()) else null
            ChaoxingNotice(id, stripTags(title.orEmpty()).ifBlank { "通知" }, stripTags(content.orEmpty()), time, unread, window)
        }
        if (list.isNotEmpty() && notices.isEmpty()) return null
        return NoticePage(notices.distinctBy { it.id }.sortedByDescending { it.timeMillis }, next)
    }

    private fun noticeWindow(row: JsonObject, content: String): WorkWindow? {
        // 只提取通知中的关联编号，不打开通知链接，也不使用标题匹配同名作业。
        val raw = unescapeHtml(row.toString()).replace("\\u0026", "&")
        fun id(key: String) = Regex("""[?&]$key=(\d+)""", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.get(1)
        val task = id("taskrefId") ?: return null
        val course = id("courseId") ?: return null
        val clazz = id("classId") ?: return null
        val (start, end) = workTimes(content)
        if (start == null && end == null) return null
        return WorkWindow(course, clazz, task, start, end)
    }

    fun stripTags(html: String): String {
        val text = html.replace(Regex("<[^>]+>"), " ")
        return unescapeHtml(text).replace(Regex("\\s+"), " ").trim()
    }

    fun unescapeHtml(text: String): String = text
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&amp;", "&")

    /** "08:00" -> 480 */
    fun clockMinutes(text: String): Int? {
        val parts = text.trim().split(':')
        if (parts.size < 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    private fun extText(value: JsonElement?): String = when (value) {
        null -> "{}"
        is JsonPrimitive -> value.contentOrNull ?: "{}"
        else -> value.toString()
    }

    private fun timestamp(value: JsonElement?): Long? {
        val text = (value as? JsonPrimitive)?.contentOrNull?.trim() ?: return null
        val raw = text.toLongOrNull() ?: return runCatching {
            val date = text.replace('/', '-').replace('年', '-').replace('月', '-').replace("日", "").replace('T', ' ')
            LocalDateTime.parse(date, workFormat).atZone(campusZone).toInstant().toEpochMilli()
        }.getOrNull()
        if (raw <= 0) return null
        return if (raw < 100_000_000_000L) raw * 1000 else raw
    }

    /** kckbData 每节一条记录；同一门课（同教师/教室/周次/教学班）连续节次合并成一条 */
    fun parseJwLessons(arr: JsonArray?): List<ChaoxingJwLesson> {
        data class Raw(
            val name: String,
            val teacher: String,
            val room: String,
            val building: String,
            val weekday: Int,
            val period: Int,
            val zc: String,
            val zcstr: String,
            val campus: String,
            val credits: String,
            val exam: String,
            val audience: String,
            val code: String,
            val groupKey: String,
        )

        val raw = arr?.mapNotNull { it as? JsonObject }?.mapNotNull { o ->
            val weekday = o.str("xingqi")?.toIntOrNull() ?: return@mapNotNull null
            val period = o.str("djc")?.toIntOrNull() ?: return@mapNotNull null
            if (weekday !in 1..7 || period <= 0) return@mapNotNull null
            val name = o.str("kcmc").orEmpty().trim()
            if (name.isBlank()) return@mapNotNull null
            Raw(
                name = name,
                teacher = o.str("tmc").orEmpty().trim(),
                room = o.str("croommc").orEmpty().trim(),
                building = o.str("jxlmc").orEmpty().trim(),
                weekday = weekday,
                period = period,
                zc = o.str("zc").orEmpty(),
                zcstr = o.str("zcstr").orEmpty(),
                campus = o.str("xqmc").orEmpty(),
                credits = o.str("xf").orEmpty(),
                exam = o.str("ksxs").orEmpty(),
                audience = o.str("jxbzc").orEmpty(),
                code = o.str("kcbh").orEmpty(),
                groupKey = listOf(
                    name, o.str("tmc").orEmpty(), o.str("croommc").orEmpty(), o.str("jxlmc").orEmpty(),
                    weekday.toString(), o.str("zc").orEmpty(), o.str("zcstr").orEmpty(), o.str("kcbh").orEmpty(),
                    o.str("jxbid").orEmpty(), o.str("xqmc").orEmpty(), o.str("jxbzc").orEmpty(),
                ).joinToString("|"),
            )
        }.orEmpty()

        return raw.groupBy { it.groupKey }.flatMap { (_, list) ->
            val sorted = list.distinctBy { it.period }.sortedBy { it.period }
            val runs = mutableListOf<Pair<Int, Int>>()
            sorted.forEach { item ->
                val last = runs.lastOrNull()
                if (last != null && item.period == last.second + 1) {
                    runs[runs.lastIndex] = last.first to item.period
                } else {
                    runs.add(item.period to item.period)
                }
            }
            val first = sorted.first()
            runs.map { (start, end) ->
                ChaoxingJwLesson(
                    name = first.name,
                    teacher = first.teacher,
                    room = first.room,
                    building = first.building,
                    weekday = first.weekday,
                    startPeriod = start,
                    endPeriod = end,
                    weeksText = jwWeeksText(first.zc, first.zcstr),
                    campus = first.campus,
                    credits = first.credits,
                    examType = first.exam,
                    audience = first.audience,
                    courseCode = first.code,
                    weekNumbers = parseWeekNumbers(first.zc, first.zcstr),
                )
            }
        }.sortedWith(compareBy({ it.weekday }, { it.startPeriod }, { it.name }))
    }

    /**
     * 解析上课周次：优先用 zcstr（逗号分隔的完整周次列表，如 "4,5,...,19"），
     * 缺失时退回 zc（如 "4-19"、"5,7,11"）。解析不出时返回空列表（按每周显示，避免漏课）。
     */
    fun parseWeekNumbers(zc: String, zcstr: String): List<Int> {
        val out = sortedSetOf<Int>()
        zcstr.split(',').forEach { token ->
            token.trim().toIntOrNull()?.takeIf { it in 1..60 }?.let { out.add(it) }
        }
        if (out.isEmpty()) {
            zc.split(',').forEach { token ->
                val t = token.trim()
                if (t.isEmpty()) return@forEach
                val range = t.split('-', limit = 2)
                if (range.size == 2) {
                    val a = range[0].trim().toIntOrNull()
                    val b = range[1].trim().toIntOrNull()
                    if (a != null && b != null && a in 1..60 && b in 1..60) {
                        if (a <= b) (a..b).forEach { if (it in 1..60) out.add(it) }
                    }
                } else {
                    t.toIntOrNull()?.takeIf { it in 1..60 }?.let { out.add(it) }
                }
            }
        }
        return out.toList()
    }

    /** 周次文案：连续 → "4-19周"；等差（如单双周）→ "5,7,…,19周"；其他 → "5,7,11周" */
    fun jwWeeksText(zc: String, zcstr: String): String {
        val nums = zcstr.split(",").mapNotNull { it.trim().toIntOrNull() }.distinct().sorted()
        if (nums.isEmpty()) return if (zc.isBlank()) "" else "${zc}周"
        if (nums.size == 1) return "第${nums.first()}周"
        val step = nums[1] - nums[0]
        if (step > 1 && nums.size >= 4 && nums.zipWithNext().all { (a, b) -> b - a == step }) {
            return "${nums.first()},${nums[1]},…,${nums.last()}周"
        }
        if (nums.last() - nums.first() + 1 == nums.size) return "${nums.first()}-${nums.last()}周"
        return nums.joinToString(",") + "周"
    }

    /**
     * 作业详情页（task-work）：抽取「开始答题」的 doHomeWork 地址与摘要。
     * 页面 JS 里是 `location.origin + _CP_ + '/work/phone/doHomeWork?...'`，取引号内路径即可。
     */
    fun parseWorkPage(html: String, now: Long = System.currentTimeMillis()): ChaoxingWorkPage? {
        if (html.isBlank()) return null
        fun link(endpoint: String) = Regex("""["'](?:/mooc-ans)?(/work/phone/$endpoint\?[^"']+)["']""")
            .find(html)?.groupValues?.get(1)?.let(::unescapeHtml).orEmpty()
        val path = link("doHomeWork")
        val review = link("selectWorkQuestionYiPiYue")
        val summary = Regex("""<p[^>]*>\s*(共包含.*?)\s*</p>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1)?.let(::stripTags).orEmpty()
        val tip = when {
            path.isNotBlank() -> ""
            html.contains("开始答题") -> "未找到开始答题链接（页面结构可能变化），请到官方端作答"
            html.contains("查看作业") || html.contains("selectWorkQuestionYiPiYue") || html.contains("已交") -> "该作业已提交，当前为查看状态"
            html.contains("已截止") || html.contains("已过期") -> "作业已截止"
            else -> "当前不可作答（可能已提交、已截止或教师设置了限制）"
        }
        val (start, end) = workTimes(html, now)
        return ChaoxingWorkPage(path, summary, tip, start, end, review)
    }

    /** “查看作业”返回整份批阅卷，不是逐题答题表单。只展示题干和选项。 */
    fun parseReviewQuestions(html: String): List<ChaoxingWorkQuestion> {
        val blocks = Regex("""(?i)<div\b[^>]*\bclass\s*=\s*["'][^"']*\bsingleQuesId\b[^"']*["'][^>]*>""")
            .findAll(html).toList()
        fun div(cls: String) = Regex("""(?is)<div\b[^>]*class=["'][^"']*\b$cls\b[^"']*["'][^>]*>(.*?)</div>""")
        val stem = div("qtContent")
        val option = div("qtDetail")
        val type = Regex("""(?is)<span[^>]*class=["'][^"']*\bstemGray\b[^"']*["'][^>]*>(.*?)</span>""")
        return blocks.mapIndexedNotNull { index, marker ->
            val block = html.substring(marker.range.last + 1, blocks.getOrNull(index + 1)?.range?.first ?: html.length)
            val body = stem.find(block)?.groupValues?.get(1) ?: return@mapIndexedNotNull null
            val caption = stripTags(type.find(block)?.groupValues?.get(1).orEmpty())
            val label = caption.trimStart('(', '（').substringBefore('，').substringBefore(',').trim().ifBlank { "题目" }
            val score = Regex("""([\d.]+)\s*分""").find(caption)?.groupValues?.get(1).orEmpty()
            val options = option.findAll(block).mapNotNull { match ->
                val parts = Regex("""^([A-Z])[.、．]\s*(.*)""").find(stripTags(match.groupValues[1])) ?: return@mapNotNull null
                ChaoxingWorkOption(parts.groupValues[1], parts.groupValues[1], parts.groupValues[2])
            }.toList()
            ChaoxingWorkQuestion(
                id = "review-$index", index = index, typeCode = "review", typeLabel = label,
                content = stripTags(body).ifBlank { "图片题，请在学习通查看原题" },
                score = score, options = options,
            )
        }
    }

    /** 提取答题页隐藏字段（有 name 用 name，否则用 id；含 uploadEnc/uploadUid/currentTime） */
    fun extractWorkHidden(html: String): Map<String, String> {
        val hidden = mutableMapOf<String, String>()
        Regex("""<input[^>]*>""").findAll(html).forEach { match ->
            val tag = match.value
            if (!tag.contains("type=\"hidden\"") && !tag.contains("type='hidden'")) return@forEach
            val name = Regex("""name="([^"]+)"""").find(tag)?.groupValues?.get(1)
                ?: Regex("""id="([^"]+)"""").find(tag)?.groupValues?.get(1)
                ?: return@forEach
            val value = Regex("""value=['"]([^'"]*)['"]""").find(tag)?.groupValues?.get(1).orEmpty()
            hidden[name] = unescapeHtml(value)
        }
        return hidden
    }

    /** 答题页总题数（答题卡进度 <b aria-hidden="true">1/4</b>）；解析不到默认 1 */
    fun parseWorkTotal(html: String): Int {
        val m = Regex("""<b[^>]*aria-hidden="true"[^>]*>\s*(\d+)\s*/\s*(\d+)\s*</b>""").find(html)
        val total = m?.groupValues?.get(2)?.toIntOrNull() ?: 1
        return total.coerceIn(1, 200)
    }

    /** 解析 doHomeWork 当前页的题目（每页一题） */
    fun parseWorkQuestion(html: String): ChaoxingWorkQuestion? {
        if (html.isBlank()) return null
        val hidden = extractWorkHidden(html)
        val typeMarker = Regex("""<h2[^>]*class="[^"]*titType[^"]*"[^>]*>(.*?)</h2>""", RegexOption.DOT_MATCHES_ALL)
            .find(html) ?: return null
        val typeLabel = stripTags(typeMarker.groupValues[1]).replace(Regex("""^\d+[.、]\s*"""), "").trim()
        val id = hidden["questionId"]?.takeIf { it.isNotBlank() }
            ?: Regex("""id="questionId"[^>]*value="(\d+)"""").find(html)?.groupValues?.get(1)
            ?: Regex("""name="(?:type|answers?)(\d+)"""").find(html)?.groupValues?.get(1)
            ?: return null
        val typeCode = hidden["type$id"].orEmpty().ifBlank {
            Regex("""name="type\d+"[^>]*value="(\d+)"""").find(html)?.groupValues?.get(1).orEmpty()
        }
        val score = hidden["score$id"].orEmpty().ifBlank {
            Regex("""name="score\d+"[^>]*value="([^"]*)"""").find(html)?.groupValues?.get(1).orEmpty()
        }
        val index = hidden["index"]?.toIntOrNull()
            ?: Regex("""<b[^>]*aria-hidden="true"[^>]*>\s*(\d+)\s*/""").find(html)?.groupValues?.get(1)?.toIntOrNull()?.minus(1)
            ?: 0
        val contentHtml = Regex("""<div[^>]*class="[^"]*ans-cc[^"]*"[^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1).orEmpty()
        val content = stripTags(contentHtml)

        val options = mutableListOf<ChaoxingWorkOption>()
        if (typeCode == "0" || typeCode == "1") {
            // 单选/多选：<span ... orichoice="A" ...>A</span><div class="centerSpan ...">选项文本</div>
            val optPattern = Regex(
                """<span([^>]*orichoice="[^"]+"[^>]*)>.*?</span>\s*(?:<div[^>]*class="[^"]*centerSpan[^"]*"[^>]*>(.*?)</div>)?""",
                RegexOption.DOT_MATCHES_ALL,
            )
            optPattern.findAll(html).forEach { m ->
                val attrs = m.groupValues[1]
                val ori = Regex("""orichoice="([^"]+)"""").find(attrs)?.groupValues?.get(1) ?: return@forEach
                val aria = Regex("""aria-label="([^"]*)"""").find(attrs)?.groupValues?.get(1).orEmpty()
                var text = stripTags(m.groupValues.getOrNull(2).orEmpty())
                if (text.isBlank()) {
                    // aria-label 形如「选项A.选项文本」
                    text = aria.substringAfter(".$ori.", "").ifBlank { aria.replace(Regex("""^选项${Regex.escape(ori)}[.、]?"""), "") }
                }
                if (options.none { it.value == ori }) {
                    options += ChaoxingWorkOption(label = ori, value = ori, text = text)
                }
            }
            options.sortBy { it.label }
        } else if (typeCode == "3") {
            // 判断题：<span data="true" ... aria-label="A.对">A</span><p ...>对</p>
            val optPattern = Regex(
                """<span[^>]*data="(true|false)"[^>]*aria-label="([^"]*)"[^>]*>.*?</span>\s*<p[^>]*>(.*?)</p>""",
                RegexOption.DOT_MATCHES_ALL,
            )
            optPattern.findAll(html).forEach { m ->
                val value = m.groupValues[1]
                val aria = m.groupValues[2]
                val label = aria.substringBefore(".").ifBlank { if (value == "true") "A" else "B" }
                val text = stripTags(m.groupValues[3]).ifBlank { aria.substringAfter(".", "") }
                if (options.none { it.value == value }) {
                    options += ChaoxingWorkOption(label = label, value = value, text = text)
                }
            }
            if (options.isEmpty()) {
                // 兜底：给标准判断选项
                options += ChaoxingWorkOption("A", "true", "对")
                options += ChaoxingWorkOption("B", "false", "错")
            }
        }

        val blanks = if (typeCode == "2") {
            val nums = Regex("""name="answer${Regex.escape(id)}(\d+)"""").findAll(html)
                .mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().sorted().toList()
            if (nums.isNotEmpty()) nums else {
                val blankNum = hidden["blankNum$id"].orEmpty()
                blankNum.split(",", "，", " ").mapNotNull { it.trim().toIntOrNull() }.distinct().sorted()
                    .ifEmpty { listOf(1) }
            }
        } else emptyList()

        return ChaoxingWorkQuestion(
            id = id,
            index = index,
            typeCode = typeCode,
            typeLabel = typeLabel.ifBlank { "题目" },
            content = content.ifBlank { "（题干解析为空，请到官方端查看）" },
            score = score,
            options = options,
            blanks = blanks,
            isMulti = typeCode == "1",
        )
    }

    /** 单页答题页解析（用于单题作业/单测）；多题请由客户端逐页调用 parseWorkQuestion */
    fun parseWorkDetail(html: String, item: ChaoxingTaskItem, doHomeWorkUrl: String): ChaoxingWorkDetail? {
        if (html.isBlank()) return null
        val hidden = extractWorkHidden(html)
        val question = parseWorkQuestion(html)
        val questions = listOfNotNull(question)
        val allSupported = questions.isNotEmpty() && questions.all { it.supportsSubmit }
        val fieldsOk = hidden["enc"].orEmpty().isNotBlank() &&
            hidden["encWork"].orEmpty().isNotBlank() &&
            hidden["workRelationAnswerId"].orEmpty().isNotBlank()
        val canSubmit = allSupported && fieldsOk
        val hint = when {
            questions.isEmpty() -> "未解析到题目（页面结构可能变化），请到官方端作答"
            !allSupported -> "含暂不支持自动作答的题型（${questions.filter { !it.supportsSubmit }.joinToString("、") { it.typeLabel }}），请到官方端完成"
            !fieldsOk -> "页面缺少提交所需字段（enc/encWork/answerId），请刷新后重试或到官方端完成"
            else -> ""
        }
        return ChaoxingWorkDetail(
            workId = item.id,
            title = item.title,
            status = item.status,
            summary = "",
            questions = questions,
            canSubmitText = canSubmit,
            hint = hint,
            doHomeWorkUrl = doHomeWorkUrl,
            hidden = hidden,
        )
    }

    /**
     * 智慧学工「查寝定位打卡」状态（GET /housemaster/sg/roomCheckPunch/getStudentInfo?cqfs=1）
     * - success=false：不在查寝时间（message 形如「未到查寝时间（2026-12-26 22:30--2026-12-26 23:30）」）
     * - success=true：data.batch（查寝批次）、data.cqrq（查寝日期）、data.result（已打卡结果，可为 null）
     */
    fun parseEveningCheck(body: String): ChaoxingEveningCheck? {
        val root = parseObject(body) ?: return null
        val success = root.str("success") == "true"
        val msg = root.str("message").orEmpty()
        val windowRegex = Regex("""(\d{1,2}:\d{2})\s*-+[^）)]*?(\d{1,2}:\d{2})""")
        if (!success) {
            val window = windowRegex.find(msg)
            return ChaoxingEveningCheck(
                inWindow = false,
                message = msg.ifBlank { "当前不在查寝时间" },
                windowText = window?.let { "${it.groupValues[1]}–${it.groupValues[2]}" }.orEmpty(),
            )
        }
        val data = root.obj("data") ?: return ChaoxingEveningCheck(false, msg.ifBlank { "查寝数据为空" }, "")
        val batch = data.obj("batch")
        val batchId = batch?.str("id").orEmpty()
        if (batch == null || batchId.isBlank()) {
            val window = windowRegex.find(msg)
            return ChaoxingEveningCheck(
                inWindow = false,
                message = msg.ifBlank { "当前没有进行中的查寝" },
                windowText = window?.let { "${it.groupValues[1]}–${it.groupValues[2]}" }.orEmpty(),
            )
        }
        val cqrq = data.str("cqrq").orEmpty()
        val result = data.obj("result")
        val jg = result?.str("jg").orEmpty()
        val resultText = when {
            jg.isBlank() -> ""
            jg == "1" -> "今日已完成在寝签到"
            else -> "已完成${eveningResultLabel(jg)}签到"
        }
        val photoRaw = batch.plainText("pzyq")
        val photoRoot = parseObject(photoRaw)
        val photoStatus = photoRoot?.str("status")?.trim()?.takeIf { it.isNotEmpty() }
            ?: photoRaw.trim().takeIf { it in setOf("0", "1", "2") }
            ?: "0"
        val photoRules = photoRoot?.arr("rules")
            ?.mapNotNull { it as? JsonObject }
            ?.filter { it.str("checked") == "true" }
            ?.mapNotNull { it.str("name") }
            ?.joinToString("；")
            .orEmpty()
        val qdwzText = batch.plainText("qdwz")
        val (ranges, rangeError) = parseQdwz(qdwzText)
        val skipKeys = setOf("qdwz", "pzyq", "id", "ldId", "cwId", "xsId", "bqfs", "cqjssj", "wgjssj", "wgjssjlx")
        val rawRows = batch.entries.mapNotNull { (k, v) ->
            if (k in skipKeys) return@mapNotNull null
            val prim = v as? JsonPrimitive ?: return@mapNotNull null
            val value = prim.contentOrNull.orEmpty()
            if (value.isBlank() || value == "null") null else eveningFieldLabel(k) to value
        }.take(20)
        return ChaoxingEveningCheck(
            inWindow = true,
            message = msg.ifBlank { "在查寝时间内" },
            windowText = "",
            date = cqrq,
            batchId = batchId,
            buildingId = batch.str("ldId").orEmpty(),
            bedId = batch.str("cwId").orEmpty(),
            studentId = batch.str("xsId").orEmpty(),
            checkMode = batch.str("bqfs").orEmpty(),
            normalEnd = batch.str("cqjssj").orEmpty(),
            lateEnd = batch.str("wgjssj").orEmpty(),
            photoStatus = photoStatus,
            photoRules = photoRules,
            ranges = ranges,
            rangeError = rangeError,
            rangeRaw = qdwzText,
            photoRaw = photoRaw,
            alreadyChecked = jg.isNotBlank(),
            resultText = resultText,
            resultTime = result?.str("sj").orEmpty(),
            rawRows = rawRows,
        )
    }

    /**
     * 解析 batch.qdwz（BD-09 范围点/围栏）。
     * 兼容：JSON 字符串或数组、被再包一层的字符串、数字为字符串、单点对象或多点数组；
     * 每项字段：lng/lat（兼容 jd/wd）、range（兼容 radius/bj，单位米）、path（多边形顶点 [{lng,lat}]）。
     * range 缺失或 <= 0（且不是合法多边形）时跳过并返回明确错误，绝不当作 0 米范围。
     */
    private fun parseQdwz(raw: String): Pair<List<ChaoxingCheckRange>, String> {
        val text = raw.trim()
        if (text.isEmpty() || text == "null" || text == "[]" || text == "{}") {
            return emptyList<ChaoxingCheckRange>() to "查寝范围未下发（qdwz 为空）"
        }
        var element = runCatching { json.parseToJsonElement(text) }.getOrNull()
            ?: return emptyList<ChaoxingCheckRange>() to "查寝范围解析失败：qdwz 不是有效 JSON"
        // qdwz 被再包一层 JSON 字符串的情况
        if (element is JsonPrimitive && element.isString) {
            element = runCatching { json.parseToJsonElement(element.content) }.getOrNull() ?: element
        }
        val items: List<JsonElement> = when (element) {
            is JsonArray -> element
            is JsonObject -> listOf(element)
            else -> return emptyList<ChaoxingCheckRange>() to "查寝范围解析失败：qdwz 不是数组或对象"
        }
        if (items.isEmpty()) return emptyList<ChaoxingCheckRange>() to "查寝范围未下发（qdwz 为空）"
        val ranges = mutableListOf<ChaoxingCheckRange>()
        val problems = mutableListOf<String>()
        items.forEachIndexed { index, item ->
            val label = "第 ${index + 1} 个范围"
            val o = item as? JsonObject
            if (o == null) {
                problems += "$label 不是对象"
                return@forEachIndexed
            }
            val path = parseQdwzPath(o["path"])
            // 纯多边形围栏项可能只带 path 而不带顶层 lng/lat：先用 path 判定，中心点缺省取首顶点
            if (path.size >= 3) {
                val lng = o.double("lng") ?: o.double("jd") ?: path.first().lng
                val lat = o.double("lat") ?: o.double("wd") ?: path.first().lat
                val radius = o.double("range") ?: o.double("radius") ?: o.double("bj")
                ranges += ChaoxingCheckRange(lng = lng, lat = lat, radius = radius?.takeIf { it > 0 } ?: 0.0, path = path)
                return@forEachIndexed
            }
            val lng = o.double("lng") ?: o.double("jd")
            val lat = o.double("lat") ?: o.double("wd")
            if (lng == null || lat == null) {
                problems += "$label 缺少经纬度（lng/lat）"
                return@forEachIndexed
            }
            val radius = o.double("range") ?: o.double("radius") ?: o.double("bj")
            if (radius == null) {
                problems += "$label 缺少半径字段 range"
            } else if (radius <= 0.0) {
                problems += "$label 半径 range=$radius 无效（需大于 0）"
            } else {
                ranges += ChaoxingCheckRange(lng = lng, lat = lat, radius = radius)
            }
        }
        return if (ranges.isEmpty()) {
            emptyList<ChaoxingCheckRange>() to "查寝范围解析失败：${problems.distinct().joinToString("；").ifBlank { "没有可用的范围点" }}"
        } else {
            // 有可用范围时仍保留问题说明（仅用于诊断展示）
            ranges to if (problems.isEmpty()) "" else "部分范围项无效：${problems.distinct().joinToString("；")}"
        }
    }

    private fun parseQdwzPath(element: JsonElement?): List<ChaoxingGeoPoint> {
        val array = when (element) {
            is JsonArray -> element
            is JsonPrimitive -> if (element.isString) {
                runCatching { json.parseToJsonElement(element.content) as? JsonArray }.getOrNull()
            } else {
                null
            }
            else -> null
        } ?: return emptyList()
        return array.mapNotNull { point ->
            when (point) {
                is JsonObject -> {
                    val lng = point.double("lng") ?: point.double("jd")
                    val lat = point.double("lat") ?: point.double("wd")
                    if (lng != null && lat != null) ChaoxingGeoPoint(lat = lat, lng = lng) else null
                }
                is JsonArray -> {
                    val lng = (point.getOrNull(0) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
                    val lat = (point.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
                    if (lng != null && lat != null) ChaoxingGeoPoint(lat = lat, lng = lng) else null
                }
                else -> null
            }
        }
    }

    fun eveningResultLabel(jg: String): String = when (jg) {
        "1" -> "在寝"
        "2" -> "晚归"
        "4" -> "异常"
        "5" -> "异常"
        else -> jg
    }

    private fun eveningFieldLabel(key: String): String = when (key) {
        "ldmc" -> "楼栋"
        "cwmc" -> "床位"
        "xsmc", "xm" -> "姓名"
        "qymc" -> "区域"
        "sfyxtsdk" -> "蓝牙信标校验"
        "tsdkxz" -> "蓝牙信标限制"
        "cqrq" -> "查寝日期"
        "cqkssj" -> "查寝开始"
        "cqsj" -> "查寝时间"
        "pcmc", "pcm" -> "查寝批次"
        "xjzp" -> "学籍照片"
        else -> key
    }

}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.int(key: String): Int =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() ?: 0

private fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

private fun JsonObject.double(key: String): Double? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

/** JSON 字符串字段或对象字段统一转成文本 */
private fun JsonObject.plainText(key: String): String =
    when (val v = this[key]) {
        is JsonPrimitive -> v.contentOrNull.orEmpty()
        null -> ""
        else -> v.toString()
    }
