package com.campushub.feature.chaoxing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.campushub.core.designsystem.CampusCard
import com.campushub.service.chaoxing.protocol.ChaoxingActivity
import com.campushub.service.chaoxing.protocol.ChaoxingPreSignStatus
import com.campushub.service.chaoxing.protocol.WorkGroup
import com.campushub.service.chaoxing.protocol.withNoticeTimes
import kotlinx.coroutines.delay

internal class TaskFeedState(private val clock: State<Long>) {
    private val expanded = mutableStateMapOf<String, Boolean>()
    val now get() = clock.value
    fun isOpen(key: String) = expanded[key] == true
    fun toggle(key: String) { expanded[key] = !isOpen(key) }
}

@Composable
internal fun rememberTaskFeed(): TaskFeedState {
    val clock = produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    return remember { TaskFeedState(clock) }
}

private fun <T> LazyListScope.taskGroup(
    state: TaskFeedState,
    key: String,
    label: String,
    rows: List<T>,
    folded: Boolean,
    itemKey: (T) -> String,
    content: @Composable (T) -> Unit,
) {
    if (rows.isEmpty()) return
    val open = !folded || state.isOpen(key)
    if (folded) {
        item(key) {
            TextButton(onClick = { state.toggle(key) }, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("$label  ${rows.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(if (open) "收起  −" else "展开  +")
                }
            }
        }
    }
    if (open) items(rows, key = itemKey) { content(it) }
}

internal fun LazyListScope.signFeed(
    state: TaskFeedState,
    controller: ChaoxingController,
    signs: List<ChaoxingActivity>,
    showCourse: Boolean,
) {
    val now = state.now
    val checks = controller.signChecks
    val groups = signs.distinctBy { it.key }.groupBy {
        when {
            checks[it.key] == ChaoxingPreSignStatus.ALREADY_SIGNED -> "已签到"
            it.expiredAt(now) || checks[it.key] == ChaoxingPreSignStatus.EXPIRED -> "已过期"
            else -> "待签到"
        }
    }
    if (groups.isNotEmpty() && "待签到" !in groups && !controller.feedLoading && controller.feedFailures == 0) {
        item { Text("当前没有待签到活动", Modifier.padding(vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    listOf("待签到", "已签到", "已过期").forEach { label ->
        val rows = groups[label].orEmpty()
        val archived = label != "待签到"
        val sorted = if (archived) rows.sortedByDescending { it.endTime ?: it.startTime }
            else rows.sortedBy { it.endTime ?: Long.MAX_VALUE }
        taskGroup(state, "sign:$label", label, sorted, archived, { "sign:${it.key}" }) { activity ->
            ActivityCard(activity, checks[activity.key], showCourse) { controller.openSign(activity) }
        }
    }
}

internal fun LazyListScope.workFeed(
    state: TaskFeedState,
    controller: ChaoxingController,
    tasks: List<CourseWork>,
    showCourse: Boolean,
) {
    val now = state.now
    val groups = tasks.distinctBy { Triple(it.course.courseId, it.course.classId, it.item.id) }.map {
        it.copy(item = it.item.withNoticeTimes(it.course, controller.notices))
    }.groupBy { it.item.groupAt(now) }
    if (groups.isNotEmpty() && WorkGroup.PENDING !in groups &&
        !controller.feedLoading && controller.feedFailures == 0) {
        item { Text("当前没有待提交作业", Modifier.padding(vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    WorkGroup.entries.forEach { group ->
        val label = when (group) {
            WorkGroup.PENDING -> "待提交"
            WorkGroup.SUBMITTED -> "已提交"
            WorkGroup.OVERDUE -> "已过期"
        }
        val archived = group != WorkGroup.PENDING
        val order = group.order
        val sorted = groups[group].orEmpty().sortedWith { a, b -> order.compare(a.item, b.item) }
        taskGroup(state, "work:$group", label, sorted, archived, {
            "work:${it.course.courseId}:${it.course.classId}:${it.item.id}"
        }) { (course, work) ->
            CampusCard(
                modifier = Modifier.padding(vertical = 5.dp),
                onClick = { controller.openWork(course, work) },
            ) {
                if (showCourse) Text(course.name, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(work.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text(work.status.ifBlank { "状态待核实" }, color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge)
                }
                if (!archived || work.startTime != null || work.endTime != null) TimeWindow(work.startTime, work.endTime)
            }
        }
    }
}
