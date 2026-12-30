package com.campushub.service.chaoxing.protocol

import com.campushub.core.data.CredentialStore
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChaoxingCacheTest {
    private class MemoryStore : CredentialStore {
        val data = mutableMapOf<String, String>()
        override suspend fun put(serviceId: String, key: String, value: String) {
            data["$serviceId.$key"] = value
        }
        override suspend fun get(serviceId: String, key: String) = data["$serviceId.$key"]
        override suspend fun remove(serviceId: String, key: String) {
            data.remove("$serviceId.$key")
        }
        override suspend fun clear(serviceId: String) {
            data.keys.removeAll { it.startsWith("$serviceId.") }
        }
    }

    private val table = ChaoxingJwTimetable(
        semester = "2026-2027-1", currentWeek = 17, week = 17,
        weekRange = "12.21-12.27", startDate = "2026-12-21",
        weeks = listOf(
            ChaoxingJwWeek(17, "12.21-12.27", "2026-12-21", "2026-12-27"),
            ChaoxingJwWeek(18, "12.28-01.03", "2026-12-28", "2027-01-03"),
        ),
        periods = listOf(ChaoxingJwPeriod(1, "08:00", "08:50")),
        lessons = listOf(ChaoxingJwLesson("课", "", "", "", 1, 1, 1, "", "", "", "", "", "", listOf(18))),
    )

    @Test
    fun snapshot_survivesNewStoreAndIsIsolatedByAccount() = runBlocking {
        val storage = MemoryStore()
        val course = ChaoxingCourse("1", "2", "", "课", "老师")
        val snapshot = ChaoxingSnapshot(
            owner = "school:1:1", timetable = table, courses = listOf(course),
            works = mapOf(course.cacheKey to listOf(ChaoxingTaskItem("3", "作业", "未交", "url", 10, 20))),
            signs = listOf(ChaoxingActivity("4", "1", "2", "课", "签到", ChaoxingSignType.NORMAL, 10, 20, 1, 0, "")),
            checks = mapOf("1:2:4" to ChaoxingPreSignStatus.ALREADY_SIGNED),
            notices = listOf(ChaoxingNotice("5", "通知", "文本", 10, true, WorkWindow("1", "2", "3", 10, 20))),
            noticeDays = 365, noticeSyncedAt = 1000,
        )
        ChaoxingSessionStore(storage).saveSnapshot(snapshot)
        val reopened = ChaoxingSessionStore(storage)
        assertEquals(snapshot, reopened.loadSnapshot(snapshot.owner))
        assertNull(reopened.loadSnapshot("school:2:2"))
        reopened.clear()
        assertNull(reopened.loadSnapshot(snapshot.owner))
    }

    @Test
    fun corruptSnapshot_isACacheMiss() = runBlocking {
        val storage = MemoryStore()
        val store = ChaoxingSessionStore(storage)
        store.saveSnapshot(ChaoxingSnapshot("user"))
        storage.data[storage.data.keys.single()] = "{"
        assertNull(store.loadSnapshot("user"))
    }

    @Test
    fun timetable_movesToCurrentWeekOfflineAndKeepsSemesterLessons() {
        val restored = table.forToday(LocalDate.of(2027, 1, 1))
        assertEquals(18, restored.currentWeek)
        assertEquals(18, restored.week)
        assertEquals("2026-12-28", restored.startDate)
        assertEquals("12.28-01.03", restored.weekRange)
        assertEquals(table.lessons, restored.lessons)
        assertEquals(1, restored.lessons.count { it.activeInWeek(restored.week) })
        val previous = restored.forWeek(17)
        assertEquals(18, previous.currentWeek)
        assertEquals(0, previous.lessons.count { it.activeInWeek(previous.week) })
        assertEquals(restored, restored.forWeek(999))
    }
}
