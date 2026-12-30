package com.campushub.service.chaoxing.protocol

import kotlinx.serialization.Serializable

/** 仅缓存账号的展示数据；不包含答题表单、草稿、附件、定位或签到提交参数。 */
@Serializable
data class ChaoxingSnapshot(
    val owner: String,
    val timetable: ChaoxingJwTimetable? = null,
    val courses: List<ChaoxingCourse> = emptyList(),
    val works: Map<String, List<ChaoxingTaskItem>> = emptyMap(),
    val signs: List<ChaoxingActivity> = emptyList(),
    val checks: Map<String, ChaoxingPreSignStatus> = emptyMap(),
    val notices: List<ChaoxingNotice> = emptyList(),
    val noticeDays: Int = 30,
    val noticeSyncedAt: Long? = null,
)

val ChaoxingAccount.cacheOwner: String get() = "$fid:$uid:$puid"
val ChaoxingCourse.cacheKey: String get() = "$courseId:$classId"
