package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.model.*
import com.mine.minechat.feature.memory.MemoryReviewViewModel
import com.mine.minechat.feature.memory.ReviewSelection
import com.mine.minechat.feature.memory.memoryReviewText

private val reviewListHeight = 360.dp

@Composable
internal fun MemoryReviewDialog(scope: MemoryScope, vm: MemoryReviewViewModel, dismiss: () -> Unit) {
    val sessions by produceState(emptyList<ChatSession>(), scope) { value = vm.choices(scope) }
    var session by remember(scope) { mutableStateOf<ChatSession?>(null) }
    val selected = remember(scope) { mutableStateListOf<ReviewSelection>() }
    val results by vm.results.collectAsStateWithLifecycle()
    val running by vm.running.collectAsStateWithLifecycle()
    session?.let { current ->
        MemoryRangeDialog(current, vm, onSelect = { range ->
            selected.removeAll { it.session.id == current.id }
            selected.add(range)
            session = null
        }, onBack = { session = null })
        return
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("回顾选定的历史对话") }, text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = reviewListHeight)) {
            if (sessions.isEmpty()) item { Text("当前范围没有可选主会话") }
            items(sessions, key = { it.id }) { row ->
                val range = selected.firstOrNull { it.session.id == row.id }
                TextButton(onClick = { session = row }, enabled = !running) {
                    Text(listOfNotNull(row.title.ifBlank { "未命名会话" }, range?.label, results[range]).joinToString(" · "))
                }
                if (range != null) TextButton(onClick = { selected.remove(range) }, enabled = !running) { Text("移出选区") }
            }
        }
    }, confirmButton = {
        TextButton(onClick = { vm.run(selected.toList()) }, enabled = selected.isNotEmpty() && !running) {
            Text(if (running) "正在回顾" else "整理选区")
        }
    }, dismissButton = { TextButton(onClick = dismiss) { Text("关闭") } })
}

@Composable
private fun MemoryRangeDialog(session: ChatSession, vm: MemoryReviewViewModel, onSelect: (ReviewSelection) -> Unit, onBack: () -> Unit) {
    val messages by produceState(emptyList<ChatMessage>(), session.id) { value = vm.timeline(session) }
    var start by remember(session.id) { mutableIntStateOf(-1) }
    var end by remember(session.id) { mutableIntStateOf(-1) }
    AlertDialog(onDismissRequest = onBack, title = { Text("依次选择起点和终点") }, text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = reviewListHeight)) {
            if (messages.isEmpty()) item { Text("暂无已完成对话") }
            items(messages.size, key = { messages[it].id }) { index ->
                val message = messages[index]
                TextButton(onClick = {
                    if (start < 0 || end >= 0 || index < start) { start = index; end = -1 } else end = index
                }) {
                    val mark = when (index) { start -> "起点 "; end -> "终点 "; else -> "" }
                    val role = if (message.role == ChatRole.User) "用户" else "助手"
                    Text(mark + (index + 1) + " · " + role + " · " + message.memoryReviewText().take(100), maxLines = 2)
                }
            }
        }
    }, confirmButton = {
        TextButton(onClick = {
            val last = if (end < 0) start else end
            onSelect(ReviewSelection(session, messages[start].id, messages[last].id, "第 " + (start + 1) + "–" + (last + 1) + " 条"))
        }, enabled = start in messages.indices) { Text("选用区间") }
    }, dismissButton = { TextButton(onClick = onBack) { Text("返回") } })
}
