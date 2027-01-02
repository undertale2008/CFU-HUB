package com.campushub.service.chaoxing.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaoxingParsingTest {
    @Test
    fun accountStudentNo_prefersExplicitFieldAndFallsBackToUname() {
        val explicit = ChaoxingParsing.parseObject("""{"studentNo":"2023123456","uname":"phone"}""")!!
        assertEquals("2023123456", ChaoxingParsing.parseAccountStudentNo(explicit))

        val unameOnly = ChaoxingParsing.parseObject("""{"uid":"1","name":"张三","uname":"2023123456"}""")!!
        assertEquals("2023123456", ChaoxingParsing.parseAccountStudentNo(unameOnly))

        val missing = ChaoxingParsing.parseObject("""{"uid":"1","name":"张三"}""")!!
        assertEquals("", ChaoxingParsing.parseAccountStudentNo(missing))
    }

    @Test
    fun reviewPage_keepsReadOnlyQuestionsSeparateFromAnswerForm() {
        val work = ChaoxingParsing.parseWorkPage("""
            <script>var answer = '/work/phone/doHomeWork?workId=7';
            var review = "/work/phone/selectWorkQuestionYiPiYue?workId=7&amp;status=3";</script>
        """)!!
        assertEquals("/work/phone/selectWorkQuestionYiPiYue?workId=7&status=3", work.reviewPath)
        val questions = ChaoxingParsing.parseReviewQuestions("""
            <div class="slideHeight ans-cc fontLabel singleQuesId" id="questionBlock1">
                1.<span class="stemGray">(单选题，25 分)</span>
                <div class="Picdiv workTextWrap qtContent"><p>测试题一</p></div>
                <div class="ptag workTextWrap qtDetail">A.选项一</div>
                <div class="ptag workTextWrap qtDetail">B.选项二</div>
            </div>
            <div class="singleQuesId">
                2.<span class="stemGray">(填空题，10 分)</span>
                <div class="workTextWrap qtContent">测试题二</div>
            </div>
        """)
        assertEquals(2, questions.size)
        assertEquals("测试题一", questions.first().content)
        assertEquals("填空题", questions.last().typeLabel)
        assertEquals("选项二", questions.first().options.last().text)
        assertTrue(questions.none { it.supportsSubmit })
    }

    @Test
    fun workWindow_usesExactCourseClassAndTaskEvenWithDuplicateTitles() {
        val notices = ChaoxingParsing.parseNotices("""
            {"result":1,"data":{"list":[{"title":"作业:《课程》作业","id":1,
            "extendParam":{"url":"?taskrefId=7&courseId=8&classId=9"},
            "content":"开始时间：2024-12-29 10:00 结束时间：2025-01-02 12:00"}]}}
        """)!!
        val course = ChaoxingCourse("8", "9", "", "课程", "")
        val task = ChaoxingTaskItem("7", "作业", "待批阅", "")
        val timed = task.withNoticeTimes(course, notices)
        assertEquals(java.time.Instant.parse("2025-01-02T04:00:00Z").toEpochMilli(), timed.endTime)
        assertNotNull(timed.startTime)
        assertTrue(timed.submitted)
        assertNull(task.copy(id = "0").withNoticeTimes(course, notices).startTime)
        assertNull(task.withNoticeTimes(course.copy(classId = "0"), notices).endTime)
    }
    @Test
    fun mobileWorkTimes_useCampusYearAndRollIntoJanuary() {
        val now = java.time.Instant.parse("2026-12-30T04:00:00Z").toEpochMilli()
        val page = ChaoxingParsing.parseWorkPage("""
            <div class="tmTimeNew"><span aria-label="开始时间12月15日10时00分00秒"></span>
            <h4 aria-hidden="true">开始时间：12-15 10:00</h4>
            <h4 aria-hidden="true">截止时间：12-15 11:00</h4></div>
        """, now)!!
        assertEquals(java.time.Instant.parse("2026-12-15T02:00:00Z").toEpochMilli(), page.startTime)
        assertEquals(java.time.Instant.parse("2026-12-15T03:00:00Z").toEpochMilli(), page.endTime)
        val item = ChaoxingTaskItem("1", "作业", "未交", "", page.startTime, page.endTime)
        assertEquals(WorkGroup.OVERDUE, item.groupAt(now))
        assertEquals(WorkGroup.PENDING, item.groupAt(page.endTime!!))
        assertEquals(WorkGroup.PENDING, item.copy(endTime = null).groupAt(now))
        assertTrue(item.copy(status = "待批阅").submitted)
        assertTrue(item.copy(status = "已互评").submitted)
        assertFalse(item.copy(status = "待互评").submitted)
        val january = ChaoxingParsing.parseWorkPage("开始时间：12-30 15:20 截止时间：01-03 16:20", now)!!
        assertEquals(java.time.Instant.parse("2027-01-03T08:20:00Z").toEpochMilli(), january.endTime)
    }

    @Test
    fun workGroup_onlyUnsubmittedPastDeadlineIsOverdue() {
        val task = ChaoxingTaskItem("1", "作业", "未交", "", startTime = 1L, endTime = 100L)
        assertEquals(WorkGroup.PENDING, task.groupAt(99L))
        assertEquals(WorkGroup.PENDING, task.groupAt(100L))
        assertEquals(WorkGroup.OVERDUE, task.groupAt(101L))
        assertEquals(WorkGroup.PENDING, task.copy(endTime = null).groupAt(101L))
        for (status in listOf("已完成", "已提交", "待批阅", "已互评", "已批阅")) {
            val submitted = task.copy(status = status)
            assertEquals(WorkGroup.SUBMITTED, submitted.groupAt(99L))
            assertEquals(WorkGroup.SUBMITTED, submitted.groupAt(101L))
            assertEquals(WorkGroup.SUBMITTED, submitted.copy(endTime = null).groupAt(101L))
            assertTrue(submitted.closedAt(101L))
        }
    }

    @Test
    fun workGroup_ordersPendingByDeadlineAndHistoryByStartWithMissingDatesLast() {
        val base = ChaoxingTaskItem("a", "作业", "未提交", "", startTime = 10L, endTime = 80L)
        val rows = listOf(
            base.copy(id = "b", startTime = 30L, endTime = 90L),
            base.copy(id = "c", startTime = null, endTime = 70L),
            base.copy(id = "d", startTime = 20L, endTime = null),
            base,
        )
        assertEquals(listOf("c", "a", "b", "d"), rows.sortedWith(WorkGroup.PENDING.order).map { it.id })
        assertEquals(listOf("b", "d", "a", "c"), rows.sortedWith(WorkGroup.SUBMITTED.order).map { it.id })
        assertEquals(listOf("b", "a", "c"), rows.filter { it.groupAt(100L) == WorkGroup.OVERDUE }
            .sortedWith(WorkGroup.OVERDUE.order).map { it.id })
    }

    @Test
    fun notice_mobileCursorAndUnreadFlag() {
        val page = ChaoxingParsing.parseNoticePage("""
            {"result":1,"data":{"lastPage":0,"lastValue":1700000001000,"lastAuxValue":42,"list":[
                {"title":"测试通知","id":7,"isread":0,"sendTime":1700000000,"insertTime":1700000001}
            ]}}
        """)!!
        assertEquals("1700000001000" to "42", page.next)
        assertTrue(page.items.single().unread)
        assertEquals(1700000000000L, page.items.single().timeMillis)
        assertTrue(ChaoxingParsing.parseNotices("""{"result":1,"data":{"lastPage":1,"lastValue":0,"lastAuxValue":0}}""")!!.isEmpty())
    }
    @Test
    fun inbox_distinguishesEmptyFromFailureAndFollowsCursor() {
        assertNull(ChaoxingParsing.parseNotices("""{"result":0,"data":{"list":[]}}"""))
        assertNull(ChaoxingParsing.parseNotices("""{"result":1,"data":{"unknown":[]}}"""))
        assertNull(ChaoxingParsing.parseNotices("""{"result":1,"data":{"list":[{}]}}"""))
        assertNull(ChaoxingParsing.parseNotices("""{"result":1,"data":{"lastPage":0}}"""))
        assertTrue(ChaoxingParsing.parseNotices("""{"result":1,"data":[]}""")!!.isEmpty())
        val page = ChaoxingParsing.parseNoticePage("""
            {"result":1,"data":{"lastPage":false,"offsetValue":123,"offsetAuxValue":"4","noticeList":[
                {"id":1,"title":"早","sendTime":1700000000},
                {"notice":{"noticeId":2,"title":"晚","sendTime":1700000001000}},
                {"noticeId":2,"title":"重复"}
            ]}}
        """)!!
        assertEquals("123" to "4", page.next)
        assertEquals(listOf("晚", "早"), page.items.map { it.title })
    }

    @Test
    fun workTimes_readAttributesLabelsAndRanges() {
        val item = ChaoxingParsing.parseTaskItems("""
            <li onclick="goTask(this);" data="work" data-start-time="1704067200">
              <p>作业</p><span>未交</span> 截止时间：2024-01-02 08:00
            </li>
        """).single()
        assertEquals(1704067200000L, item.startTime)
        assertEquals(1704153600000L, item.endTime)
        val page = ChaoxingParsing.parseWorkPage("<div>2024/1/1 08:00 至 2024/1/2 08:00</div>")!!
        assertEquals(item.startTime, page.startTime)
        assertEquals(item.endTime, page.endTime)
        assertNull(ChaoxingParsing.parseWorkPage("<div>截止时间：2024-02-31 00:00</div>")!!.endTime)
    }

    @Test
    fun preSign_unknownIsNotReadyAndSignedSurvivesExpiry() {
        assertNull(ChaoxingParsing.parsePreSignStatus("<div>用户登录</div>"))
        assertEquals(ChaoxingPreSignStatus.ALREADY_SIGNED, ChaoxingParsing.parsePreSignStatus("signstatus=1 下次早点哦"))
    }

    @Test
    fun preSignStatus_readsSignStatusFromHtml() {
        val already = """<script>window.__data = {"primaryAttend": {"status": 1, "id": 123}};</script>"""
        assertEquals(ChaoxingPreSignStatus.ALREADY_SIGNED, ChaoxingParsing.parsePreSignStatus(already))

        val legacy = """<p>signstatus = 0</p>"""
        assertEquals(ChaoxingPreSignStatus.READY, ChaoxingParsing.parsePreSignStatus(legacy))

        assertEquals(
            ChaoxingPreSignStatus.EXPIRED,
            ChaoxingParsing.parsePreSignStatus("<div>同学下次早点哦</div>"),
        )
        assertEquals(
            ChaoxingPreSignStatus.NO_PERMISSION,
            ChaoxingParsing.parsePreSignStatus("<p>校验失败，未查询到活动数据</p>"),
        )
    }

    @Test
    fun activities_keepsOnlySignTypesAndCarriesExt() {
        val body = """
            {
              "result": 1,
              "data": {
                "ext": "{\"foo\":1}",
                "activeList": [
                  {"id": 1001, "type": 2, "otherId": 0, "nameOne": "签到", "startTime": 1790000000000, "endTime": 1790003600000, "status": 1, "userStatus": 0},
                  {"id": 1002, "type": 11, "otherId": 0, "nameOne": "作业", "status": 1, "userStatus": 0},
                  {"id": 1003, "type": 74, "otherId": 4, "nameOne": "12.20", "startTime": 1789000000, "endTime": 1789003000, "status": 2, "userStatus": 1}
                ]
              }
            }
        """.trimIndent()
        val list = ChaoxingParsing.parseActivities(body, "course1", "class1", "高等数学")
        assertNotNull(list)
        assertEquals(2, list!!.size)
        val first = list.first { it.activeId == "1001" }
        assertEquals(ChaoxingSignType.NORMAL, first.signType)
        assertEquals("高等数学", first.courseName)
        assertTrue(first.ongoing)
        assertFalse(first.expiredAt(1790000000000L))
        assertTrue(first.expiredAt(1790003600000L))
        assertTrue(first.copy(status = 2, endTime = null).expiredAt(1790000000000L))
        assertTrue(first.ext.contains("foo"))
        val second = list.first { it.activeId == "1003" }
        assertEquals("课堂签到", second.title)
        assertEquals(ChaoxingSignType.LOCATION, second.signType)
        assertEquals(1_789_000_000_000L, second.startTime)
        assertFalse(second.ongoing)
    }

    @Test
    fun signOutcome_mapsServerResponses() {
        assertEquals(ChaoxingSignOutcome.Signed, ChaoxingParsing.parseSignOutcome("success"))
        assertEquals(ChaoxingSignOutcome.NeedsCaptcha, ChaoxingParsing.parseSignOutcome("validate_abc"))

        val expired = ChaoxingParsing.parseSignOutcome("success2") as ChaoxingSignOutcome.Failed
        assertEquals(ChaoxingSignFailureCode.EXPIRED, expired.code)

        val already = ChaoxingParsing.parseSignOutcome("您已签到过了") as ChaoxingSignOutcome.Failed
        assertEquals(ChaoxingSignFailureCode.ALREADY_SIGNED, already.code)

        val position = ChaoxingParsing.parseSignOutcome("errorLocation_12.5") as ChaoxingSignOutcome.Failed
        assertEquals(ChaoxingSignFailureCode.WRONG_POSITION, position.code)
        assertTrue(position.message.contains("12.5"))

        val qr = ChaoxingParsing.parseSignOutcome("fail-need-qrcode") as ChaoxingSignOutcome.Failed
        assertEquals(ChaoxingSignFailureCode.QR_EXPIRED, qr.code)

        val env = ChaoxingParsing.parseSignOutcome("签到环境异常，请重新进入签到页") as ChaoxingSignOutcome.Failed
        assertEquals(ChaoxingSignFailureCode.ENVIRONMENT, env.code)

        val face = ChaoxingParsing.parseSignOutcome("faceFail_2") as ChaoxingSignOutcome.Failed
        assertEquals(ChaoxingSignFailureCode.FACE_REQUIRED, face.code)
        assertEquals("活体检测失败", face.message)
    }

    @Test
    fun lessons_parsesSectionTimesAndWeeks() {
        val body = """
            {
              "data": {
                "curriculum": {
                  "firstWeekDate": 1788000000000,
                  "lessonTimeConfigArray": ["08:00-08:45", "08:55-09:40", "10:00-10:45"]
                },
                "lessonArray": [
                  {"name": "高等数学", "dayOfWeek": 1, "beginNumber": 1, "length": 2, "weeks": "1,2,3,4", "teacherName": "张老师", "location": "教A101", "courseId": 11, "classId": 22},
                  {"name": "无节次", "dayOfWeek": 2, "beginNumber": 9, "length": 1, "weeks": "1"}
                ]
              }
            }
        """.trimIndent()
        val table = ChaoxingParsing.parseLessons(body)
        assertNotNull(table)
        assertEquals(1, table!!.lessons.size)
        val lesson = table.lessons.first()
        assertEquals(480, lesson.startMinute)
        assertEquals(580, lesson.endMinute)
        assertEquals(setOf(1, 2, 3, 4), lesson.weeks)
        assertEquals("张老师", lesson.teacher)
        assertNull(ChaoxingParsing.clockMinutes("bad"))
    }

    @Test
    fun activeInfo_parsesFlagsAndUsableLocation() {
        val body = """
            {
              "data": {
                "otherId": "4", "nameOne": "位置签到", "clazzid": "c1", "courseId": "k1",
                "starttime": 1790000000000, "endTime": 1790003600000,
                "ifNeedVCode": 0, "openCheckFaceFlag": 0, "ifopenAddress": 1, "ifphoto": 0,
                "ifrefreshewm": 0, "locationRange": 100,
                "locationLatitude": 42.25, "locationLongitude": 118.87, "numberCount": 4
              }
            }
        """.trimIndent()
        val info = ChaoxingParsing.parseActiveInfo(body)
        assertNotNull(info)
        assertEquals(ChaoxingSignType.LOCATION, info!!.signType)
        assertTrue(info.needLocation)
        assertFalse(info.needCaptcha)
        assertEquals(42.25, info.locationLatitude!!, 1e-6)
        assertEquals(100, info.locationRange)
        assertEquals(4, info.signCodeLength)
    }

    @Test
    fun taskItems_parsesWorkListHtml() {
        val html = """
            <ul class="nav">
              <li onclick="goTask(this);" data="https://mooc1-api.chaoxing.com/mooc-ans/android/mtaskmsgspecial?taskrefId=7002&msgId=0&type=work" data1="7002">
                <img src="x.png">
                <div><p>示例作业甲</p><span>待批阅</span></div>
              </li>
              <li onclick="goTask(this);" data="https://mooc1-api.chaoxing.com/mooc-ans/android/mtaskmsgspecial?taskrefId=7001" data1="7001">
                <div><p>阶段性考试</p><span>未交</span></div>
              </li>
            </ul>
        """.trimIndent()
        val items = ChaoxingParsing.parseTaskItems(html)
        assertEquals(2, items.size)
        assertEquals("示例作业甲", items[0].title)
        assertEquals("待批阅", items[0].status)
        assertEquals("7002", items[0].id)
        assertTrue(items[0].detailUrl.contains("taskrefId=7002"))
        assertEquals("未交", items[1].status)
    }

    @Test
    fun notices_parsesWrappedAndEmptyLists() {
        val body = """
            {"result":1,"data":{"list":[
              {"id":"1001","title":"关于开展期中教学检查的通知","content":"<p>请各位同学…</p>","createTime":1790000000000}
            ]}}
        """.trimIndent()
        val notices = ChaoxingParsing.parseNotices(body)
        assertEquals(1, notices!!.size)
        assertEquals("关于开展期中教学检查的通知", notices[0].title)
        assertEquals("请各位同学…", notices[0].content)

        val empty = ChaoxingParsing.parseNotices("""{"result":1,"data":{"lastPage":1,"pageSize":100}}""")
        assertTrue(empty!!.isEmpty())
    }

    @Test
    fun jwLessons_mergesConsecutivePeriods_andKeepsSplitBlocksSeparate() {
        // 周一第3、4节同一门课（合并为 3-4）；第3节与第5节不连续（分开）；高数单双周文案
        val body = """
            [
              {"kcmc":"示例课程甲","tmc":"示例教师","croommc":"示例教室101","jxlmc":"示例教学楼","xingqi":1,"djc":3,"zc":"4-19","zcstr":"4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19","xqmc":"本部","xf":"3","ksxs":"考试","jxbzc":"示例班级","kcbh":"TEST001","jxbid":"j1"},
              {"kcmc":"示例课程甲","tmc":"示例教师","croommc":"示例教室101","jxlmc":"示例教学楼","xingqi":1,"djc":4,"zc":"4-19","zcstr":"4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19","xqmc":"本部","xf":"3","ksxs":"考试","jxbzc":"示例班级","kcbh":"TEST001","jxbid":"j1","jxbmc":"同课不同教务班名"},
              {"kcmc":"示例课程乙","tmc":"示例教师","croommc":"","jxlmc":"","xingqi":4,"djc":3,"zc":"5-5,7-7,9-9,11-11,13-13,15-15,17-17,19-19","zcstr":"5,7,9,11,13,15,17,19","xqmc":"本部","xf":"3","ksxs":"考试","jxbzc":"示例班级","kcbh":"TEST001","jxbid":"j2"},
              {"kcmc":"示例课程乙","tmc":"示例教师","croommc":"","jxlmc":"","xingqi":4,"djc":4,"zc":"5-5,7-7,9-9,11-11,13-13,15-15,17-17,19-19","zcstr":"5,7,9,11,13,15,17,19","xqmc":"本部","xf":"3","ksxs":"考试","jxbzc":"示例班级","kcbh":"TEST001","jxbid":"j2"},
              {"kcmc":"示例课程丙","tmc":"示例教师","croommc":"示例教室102","jxlmc":"","xingqi":5,"djc":9,"zc":"4-19","zcstr":"4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19","xqmc":"本部","xf":"2","ksxs":"考查","jxbzc":"","kcbh":"X1","jxbid":"j3"},
              {"kcmc":"示例课程丙","tmc":"示例教师","croommc":"示例教室102","jxlmc":"","xingqi":5,"djc":10,"zc":"4-19","zcstr":"4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19","xqmc":"本部","xf":"2","ksxs":"考查","jxbzc":"","kcbh":"X1","jxbid":"j3"}
            ]
        """.trimIndent()
        val arr = kotlinx.serialization.json.Json.parseToJsonElement(body) as kotlinx.serialization.json.JsonArray
        val lessons = ChaoxingParsing.parseJwLessons(arr)
        assertEquals(3, lessons.size)
        val english = lessons.first { it.name == "示例课程甲" }
        assertEquals(1, english.weekday)
        assertEquals(3, english.startPeriod)
        assertEquals(4, english.endPeriod)
        assertEquals("第3-4节", english.periodText)
        assertEquals("示例教室101", english.placeText)
        assertEquals("4-19周", english.weeksText)
        assertEquals("3", english.credits)
        val math = lessons.first { it.name == "示例课程乙" }
        assertEquals("5,7,…,19周", math.weeksText)
        assertEquals("地点未公布", math.placeText)
        val military = lessons.first { it.name == "示例课程丙" }
        assertEquals(9, military.startPeriod)
        assertEquals(10, military.endPeriod)
    }

    @Test
    fun parseWeekNumbers_handlesListRangeAndFallsBackToEveryWeek() {
        assertEquals(
            (4..19).toList(),
            ChaoxingParsing.parseWeekNumbers("4-19", "4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19"),
        )
        assertEquals(listOf(5, 7, 9, 11), ChaoxingParsing.parseWeekNumbers("5,7,9,11", ""))
        assertEquals(listOf(5, 7, 9, 11), ChaoxingParsing.parseWeekNumbers("", "5,7,9,11"))
        assertEquals((4..19).toList(), ChaoxingParsing.parseWeekNumbers("4-19", ""))
        assertEquals(emptyList<Int>(), ChaoxingParsing.parseWeekNumbers("", ""))
        // 周次未知时按每周都显示，避免接口字段变化导致漏课
        val unknown = ChaoxingParsing.parseJwLessons(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """[{"kcmc":"测试课","xingqi":1,"djc":1,"zc":"","zcstr":"","croommc":"A101"}]""",
            ).let { it as kotlinx.serialization.json.JsonArray },
        ).single()
        assertTrue(unknown.activeInWeek(1))
        assertTrue(unknown.weekNumbers.isEmpty())
        val odd = ChaoxingParsing.parseJwLessons(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """[{"kcmc":"单周课","xingqi":3,"djc":3,"zc":"5-5,7-7,9-9","zcstr":"5,7,9"}]""",
            ).let { it as kotlinx.serialization.json.JsonArray },
        ).single()
        assertTrue(odd.activeInWeek(7))
        assertFalse(odd.activeInWeek(8))
        assertEquals(listOf(5, 7, 9), odd.weekNumbers)
    }

    @Test
    fun jwWeeksText_handlesSingleAndIrregularWeeks() {
        assertEquals("第17周", ChaoxingParsing.jwWeeksText("17", "17"))
        assertEquals("4-19周", ChaoxingParsing.jwWeeksText("4-19", "4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19"))
        assertEquals("5,7,11周", ChaoxingParsing.jwWeeksText("5,7,11", "5,7,11"))
        assertEquals("", ChaoxingParsing.jwWeeksText("", ""))
    }

    @Test
    fun eveningCheck_parsesOutOfWindowMessage() {
        val body = """{"success":false,"code":20001,"message":"未到查寝时间（2026-12-26 22:30--2026-12-26 23:30）","data":{}}"""
        val check = ChaoxingParsing.parseEveningCheck(body)!!
        assertFalse(check.inWindow)
        assertEquals("22:30–23:30", check.windowText)
        assertTrue(check.message.contains("未到查寝时间"))
    }

    @Test
    fun eveningCheck_parsesInWindowBatchAndResult() {
        val body = """{"success":true,"message":"成功","data":{"cqrq":"2026-12-26","batch":{"id":"pc1","ldId":"l1","cwId":"c1","xsId":"x1","bqfs":"1","cqjssj":"23:30","wgjssj":"23:59","qdwz":"[{\"lng\":118.914344,\"lat\":42.24285,\"range\":200}]","pzyq":"{\"status\":\"0\",\"rules\":[]}"},"result":null}}"""
        val check = ChaoxingParsing.parseEveningCheck(body)!!
        assertTrue(check.inWindow)
        assertEquals("2026-12-26", check.date)
        assertEquals("pc1", check.batchId)
        assertEquals("1", check.checkMode)
        assertEquals("23:30", check.normalEnd)
        assertEquals("23:59", check.lateEnd)
        assertEquals("0", check.photoStatus)
        assertEquals(1, check.ranges.size)
        assertEquals(200.0, check.ranges[0].radius, 0.001)
        assertFalse(check.alreadyChecked)

        val done = """{"success":true,"data":{"cqrq":"2026-12-26","batch":{"id":"pc1","bqfs":"1"},"result":{"jg":"1","sj":"2026-12-26 22:35:00","pcId":"pc1"}}}"""
        val checked = ChaoxingParsing.parseEveningCheck(done)!!
        assertTrue(checked.alreadyChecked)
        assertEquals("今日已完成在寝签到", checked.resultText)
        assertEquals("2026-12-26 22:35:00", checked.resultTime)
    }

    @Test
    fun eveningCheck_parsesQdwzStringNumbersAndMultipleRanges() {
        val body = """
            {"success":true,"message":"成功","data":{"cqrq":"2026-12-29","batch":{
              "id":"pc2","ldId":"l1","cwId":"c1","xsId":"x1","bqfs":"1","cqjssj":"23:30","wgjssj":"00:00",
              "qdwz":"[{\"lng\":\"120.10001\",\"lat\":\"40.10001\",\"range\":\"10\"},{\"lng\":120.1010,\"lat\":40.1010,\"range\":25.5}]",
              "pzyq":"{\"status\":2,\"rules\":[{\"name\":\"人脸识别\",\"checked\":true}],\"faceThreshold\":\"60\"}"
            },"result":null}}
        """.trimIndent()
        val check = ChaoxingParsing.parseEveningCheck(body)!!
        assertTrue(check.inWindow)
        assertEquals("2", check.photoStatus)
        assertEquals("人脸识别", check.photoRules)
        assertTrue(check.photoRaw.contains("faceThreshold"))
        assertEquals("", check.rangeError)
        assertEquals(2, check.ranges.size)
        assertEquals(120.10001, check.ranges[0].lng, 1e-9)
        assertEquals(40.10001, check.ranges[0].lat, 1e-9)
        assertEquals(10.0, check.ranges[0].radius, 1e-9)
        assertFalse(check.ranges[0].isPolygon)
        assertEquals(25.5, check.ranges[1].radius, 1e-9)
    }

    @Test
    fun eveningCheck_parsesQdwzAsArrayOrSingleObject() {
        val asArray = """{"success":true,"data":{"cqrq":"2026-12-29","batch":{"id":"pc3","bqfs":"1","qdwz":[{"lng":118.9,"lat":42.2,"range":"12"}],"pzyq":{"status":1}}}}"""
        val check1 = ChaoxingParsing.parseEveningCheck(asArray)!!
        assertEquals(1, check1.ranges.size)
        assertEquals(12.0, check1.ranges[0].radius, 1e-9)
        assertEquals("1", check1.photoStatus)

        val singleObject = """{"success":true,"data":{"cqrq":"2026-12-29","batch":{"id":"pc4","bqfs":"1","qdwz":{"lng":"118.91","lat":"42.21","range":"8.5"}}}}"""
        val check2 = ChaoxingParsing.parseEveningCheck(singleObject)!!
        assertEquals(1, check2.ranges.size)
        assertEquals(118.91, check2.ranges[0].lng, 1e-9)
        assertEquals(8.5, check2.ranges[0].radius, 1e-9)
        assertEquals("0", check2.photoStatus)
    }

    @Test
    fun eveningCheck_missingOrInvalidRange_reportsClearErrorInsteadOfZeroMeters() {
        val missingRange = """{"success":true,"data":{"cqrq":"2026-12-29","batch":{"id":"pc5","bqfs":"1","qdwz":"[{\"lng\":118.9,\"lat\":42.2}]"}}}"""
        val check1 = ChaoxingParsing.parseEveningCheck(missingRange)!!
        assertTrue(check1.ranges.isEmpty())
        assertTrue(check1.rangeError.contains("缺少半径"))

        val zeroRange = """{"success":true,"data":{"cqrq":"2026-12-29","batch":{"id":"pc6","bqfs":"1","qdwz":"[{\"lng\":118.9,\"lat\":42.2,\"range\":0}]"}}}"""
        val check2 = ChaoxingParsing.parseEveningCheck(zeroRange)!!
        assertTrue(check2.ranges.isEmpty())
        assertTrue(check2.rangeError.contains("无效"))

        val negativeRange = """{"success":true,"data":{"cqrq":"2026-12-29","batch":{"id":"pc7","bqfs":"1","qdwz":"[{\"lng\":118.9,\"lat\":42.2,\"range\":\"-5\"}]"}}}"""
        val check3 = ChaoxingParsing.parseEveningCheck(negativeRange)!!
        assertTrue(check3.ranges.isEmpty())
        assertTrue(check3.rangeError.contains("无效"))

        val emptyQdwz = """{"success":true,"data":{"cqrq":"2026-12-29","batch":{"id":"pc8","bqfs":"1","qdwz":""}}}"""
        val check4 = ChaoxingParsing.parseEveningCheck(emptyQdwz)!!
        assertTrue(check4.ranges.isEmpty())
        assertTrue(check4.rangeError.contains("qdwz"))
    }

    @Test
    fun eveningCheck_parsesPolygonPathFence() {
        val body = """
            {"success":true,"data":{"cqrq":"2026-12-29","batch":{"id":"pc9","bqfs":"1",
              "qdwz":"[{\"lng\":118.905,\"lat\":42.205,\"range\":0,\"path\":[{\"lng\":118.9,\"lat\":42.2},{\"lng\":118.91,\"lat\":42.2},{\"lng\":118.91,\"lat\":42.21},{\"lng\":118.9,\"lat\":42.21}]}]",
              "pzyq":"{\"status\":\"0\",\"rules\":[]}"}}}
        """.trimIndent()
        val check = ChaoxingParsing.parseEveningCheck(body)!!
        assertEquals(1, check.ranges.size)
        val range = check.ranges[0]
        assertTrue(range.isPolygon)
        assertEquals(4, range.path.size)
        assertTrue(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(42.205, 118.905)))
        assertFalse(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(42.215, 118.905)))
    }

    @Test
    fun eveningCheck_parsesPathOnlyPolygonWithoutTopLevelLatLng() {
        val body = """
            {"success":true,"data":{"cqrq":"2026-12-29","batch":{"id":"pc10","bqfs":"1",
              "qdwz":"[{\"path\":[{\"lng\":118.9,\"lat\":42.2},{\"lng\":118.91,\"lat\":42.2},{\"lng\":118.91,\"lat\":42.21},{\"lng\":118.9,\"lat\":42.21}]}]",
              "pzyq":"{\"status\":\"0\",\"rules\":[]}"}}}
        """.trimIndent()
        val check = ChaoxingParsing.parseEveningCheck(body)!!
        assertEquals(1, check.ranges.size)
        val range = check.ranges[0]
        assertTrue(range.isPolygon)
        assertEquals(118.9, range.lng, 0.0001)
        assertEquals(42.2, range.lat, 0.0001)
        assertTrue(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(42.205, 118.905)))
        assertFalse(ChaoxingGeo.isInsideRange(range, ChaoxingGeoPoint(42.215, 118.905)))
    }

    @Test
    fun parseWorkPage_extractsDoHomeWorkAndSummary() {
        val html = """
            <script>function jump(){ var url = location.origin + _CP_ + '/work/phone/doHomeWork?courseId=8006&workId=8001&enc=3936cd97&keyboardDisplayRequiresUserAction=1' + '&' + ios; }</script>
            <div class="zwork_info"><p>共包含1道题目，其中简答题1道。</p></div>
            <input onclick="jump()" type="button" value="开始答题" />
        """.trimIndent()
        val page = ChaoxingParsing.parseWorkPage(html)!!
        assertEquals("/work/phone/doHomeWork?courseId=8006&workId=8001&enc=3936cd97&keyboardDisplayRequiresUserAction=1", page.doHomeWorkPath)
        assertEquals("共包含1道题目，其中简答题1道。", page.summary)
        assertEquals("", page.tip)

        val done = ChaoxingParsing.parseWorkPage("<div>查看作业</div>")!!
        assertEquals("", done.doHomeWorkPath)
        assertTrue(done.tip.contains("已提交"))
    }

    @Test
    fun parseWorkDetail_readsSubjectiveQuestionAndHiddenFields() {
        val item = ChaoxingTaskItem(id = "8001", title = "示例作业", status = "未交", detailUrl = "https://mooc1-api.chaoxing.com/mooc-ans/android/mtaskmsgspecial?taskrefId=8001")
        val html = """
            <input type="hidden" id="workRelationAnswerId" name="workRelationAnswerId" value="8002"/>
            <input type="hidden" id="uploadEnc" value="upenc123"/>
            <input type="hidden" id="uploadUid" value="8016"/>
            <input type="hidden" id="currentTime" value="8027"/>
            <input type="hidden" id="enc" name="enc" value="enc123"/>
            <input type="hidden" id="encWork" name="encWork" value="work123"/>
            <input type="hidden" id="source" name="source" value="0"/>
            <input type="hidden" id="vx" name="vx" value="0" />
            <input type="hidden" id="courseId" name="courseId" value="8006"/>
            <input type="hidden" id="workRelationId" name="workRelationId" value="8001" />
            <input type="hidden" id="classId" name="classId" value="8018" />
            <input type="hidden" id="workTimesEnc" name="workTimesEnc" value="" />
            <div class="pad30"><div><span class="focusSpan" aria-label="1. 简答题"></span><h2 class="titType" aria-hidden="true">1. 简答题</h2></div>
            <div class="ans-cc timuStyle fontLabel workWrap" ><span aria-label="题干"></span><p>Write OK to finish.<br></p></div><div id="redioContent"></div></div>
            <input type="hidden" name="answer8019" id="answerEditor" value='' class="answerInput" />
            <input type="hidden" id="isAccessibleCustomFid" name="isAccessibleCustomFid" value="0">
            <input type="hidden" name="type8019" value="4"/>
            <input type="hidden" name="score8019" value="100.0"/>
            <input type="hidden" name="questionId" id="questionId" value="8019"/>
            <input type="hidden" name="index" id="index" value="0"/>
        """.trimIndent()
        val d = ChaoxingParsing.parseWorkDetail(html, item, "https://mooc1-api.chaoxing.com/mooc-ans/work/phone/doHomeWork?x=1")!!
        assertEquals("8001", d.workId)
        assertEquals(1, d.questions.size)
        val q = d.questions[0]
        assertEquals("8019", q.id)
        assertEquals("4", q.typeCode)
        assertEquals("简答题", q.typeLabel)
        assertEquals("Write OK to finish.", q.content)
        assertEquals("100.0", q.score)
        assertEquals("8002", d.hidden["workRelationAnswerId"])
        assertEquals("enc123", d.hidden["enc"])
        assertEquals("work123", d.hidden["encWork"])
        assertEquals("upenc123", d.hidden["uploadEnc"])
        assertEquals("8016", d.hidden["uploadUid"])
        assertEquals("8027", d.hidden["currentTime"])
        assertTrue(d.canSubmitText)
        assertEquals("", d.hint)
    }

    @Test
    fun parseWorkDetail_parsesSingleChoiceOptions() {
        val item = ChaoxingTaskItem(id = "1", title = "单选题", status = "未交", detailUrl = "https://x")
        val html = """
            <input type="hidden" name="workRelationAnswerId" value="9"/>
            <input type="hidden" name="enc" value="e"/><input type="hidden" name="encWork" value="w"/>
            <input type="hidden" name="questionId" id="questionId" value="8004"/>
            <input type="hidden" name="index" id="index" value="0"/>
            <h2 class="titType">1. 单选题</h2><div class="ans-cc timuStyle"><span aria-label="题干"></span><p>1+1=?</p></div>
            <span data="answer8004" class="choose check" aria-label="选项A.1" orichoice="A">A</span> <div aria-hidden="true" id="A" class="centerSpan workWrap">1</div>
            <span data="answer8004" class="choose check" aria-label="选项B.2" orichoice="B">B</span> <div aria-hidden="true" id="B" class="centerSpan workWrap">2</div>
            <input type="hidden" name="type8004" value="0"/><input type="hidden" name="score8004" value="25.0"/>
        """.trimIndent()
        val d = ChaoxingParsing.parseWorkDetail(html, item, "https://x")!!
        val q = d.questions[0]
        assertEquals("0", q.typeCode)
        assertEquals("单选题", q.typeLabel)
        assertEquals(2, q.options.size)
        assertEquals("A", q.options[0].value)
        assertEquals("1", q.options[0].text)
        assertEquals("B", q.options[1].value)
        assertEquals("2", q.options[1].text)
        assertEquals("0", q.index.toString())
        assertTrue(q.isObjective)
        assertFalse(q.isMulti)
        assertTrue(d.canSubmitText)
    }

    @Test
    fun parseWorkDetail_parsesMultiChoiceAndJudge() {
        val item = ChaoxingTaskItem(id = "2", title = "多选判断", status = "未交", detailUrl = "https://x")
        val multiHtml = """
            <input type="hidden" name="workRelationAnswerId" value="9"/><input type="hidden" name="enc" value="e"/><input type="hidden" name="encWork" value="w"/>
            <input type="hidden" name="questionId" value="8005"/><input type="hidden" name="index" value="1"/>
            <h2 class="titType">2. 多选题</h2><div class="ans-cc"><p>Select even numbers.</p></div>
            <span data="8005" class="dxcheck" aria-label="选项A.2" orichoice="A">A</span> <div class="centerSpan workWrap">2</div>
            <span data="8005" class="dxcheck" aria-label="选项B.3" orichoice="B">B</span> <div class="centerSpan workWrap">3</div>
            <span data="8005" class="dxcheck" aria-label="选项C.4" orichoice="C">C</span> <div class="centerSpan workWrap">4</div>
            <input type="hidden" name="answers8005" value=""/><input type="hidden" name="type8005" value="1"/>
        """.trimIndent()
        val multi = ChaoxingParsing.parseWorkDetail(multiHtml, item, "https://x")!!.questions[0]
        assertEquals("1", multi.typeCode)
        assertTrue(multi.isMulti)
        assertEquals(listOf("A", "B", "C"), multi.options.map { it.value })
        assertEquals(listOf("2", "3", "4"), multi.options.map { it.text })

        val judgeHtml = """
            <input type="hidden" name="workRelationAnswerId" value="9"/><input type="hidden" name="enc" value="e"/><input type="hidden" name="encWork" value="w"/>
            <input type="hidden" name="questionId" value="8009"/><input type="hidden" name="index" value="2"/>
            <h2 class="titType">3. 判断题</h2><div class="ans-cc"><p>The sky is blue.</p></div>
            <div class="clearfix Answer"><span data="true" class="check fl" aria-label="A.对">A</span><p class="fl">对</p></div>
            <div class="clearfix Answer"><span data="false" class="check fl" aria-label="B.错">B</span><p class="fl">错</p></div>
            <input type="hidden" name="answer8009" value=""/><input type="hidden" name="type8009" value="3"/>
        """.trimIndent()
        val judge = ChaoxingParsing.parseWorkDetail(judgeHtml, item, "https://x")!!.questions[0]
        assertEquals("3", judge.typeCode)
        assertFalse(judge.isMulti)
        assertEquals(listOf("true", "false"), judge.options.map { it.value })
        assertEquals(listOf("对", "错"), judge.options.map { it.text })
    }

    @Test
    fun parseWorkDetail_parsesFillBlanks() {
        val item = ChaoxingTaskItem(id = "3", title = "填空题", status = "未交", detailUrl = "https://x")
        val html = """
            <input type="hidden" name="workRelationAnswerId" value="9"/><input type="hidden" name="enc" value="e"/><input type="hidden" name="encWork" value="w"/>
            <input type="hidden" name="questionId" value="8010"/><input type="hidden" name="index" value="0"/>
            <h2 class="titType">1. 填空题</h2><div class="ans-cc"><p>1+1=___, 2+2=___</p></div>
            <textarea name="answer80101" id="answer80101" style="display:none;"></textarea>
            <textarea name="answer80102" id="answer80102" style="display:none;"></textarea>
            <input type="hidden" name="type8010" value="2"/><input type="hidden" name="blankNum8010" value="1,2,"/>
        """.trimIndent()
        val q = ChaoxingParsing.parseWorkDetail(html, item, "https://x")!!.questions[0]
        assertEquals("2", q.typeCode)
        assertTrue(q.isFill)
        assertEquals(listOf(1, 2), q.blanks)
    }

    @Test
    fun parseWorkDetail_marksUnknownTypeUnsupported_andParsesTotal() {
        val item = ChaoxingTaskItem(id = "4", title = "未知题型", status = "未交", detailUrl = "https://x")
        val html = """
            <input type="hidden" name="workRelationAnswerId" value="9"/><input type="hidden" name="enc" value="e"/><input type="hidden" name="encWork" value="w"/>
            <input type="hidden" name="questionId" value="123"/><input type="hidden" name="index" value="0"/>
            <h2 class="titType">1. 连线题</h2><div class="ans-cc"><p>连线</p></div>
            <input type="hidden" name="type123" value="9"/>
            <b aria-hidden="true">2/4</b>答题卡
        """.trimIndent()
        val d = ChaoxingParsing.parseWorkDetail(html, item, "https://x")!!
        assertFalse(d.canSubmitText)
        assertTrue(d.hint.contains("连线题"))
        assertEquals(4, ChaoxingParsing.parseWorkTotal(html))
        assertEquals(1, ChaoxingParsing.parseWorkTotal("<p>no progress</p>"))
    }
}
