package com.mine.minechat.feature.memory.component

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import com.mine.minechat.core.model.*
import com.mine.minechat.feature.memory.MemoryReviewViewModel
import org.koin.androidx.compose.koinViewModel
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ScopedMemoryHistory(
    scope: MemoryScope,
    changes: List<MemoryChange>,
    status: MemoryConsolidationStatus,
    sessions: List<ChatSession>,
    onOpenSession: (String) -> Unit,
    onDismiss: () -> Unit,
    vm: MemoryReviewViewModel = koinViewModel(),
) {
    var review by remember(scope) { mutableStateOf(false) }
    var selected by remember(scope) { mutableStateOf<MemoryChange?>(null) }
    if (review) {
        MemoryReviewDialog(scope, vm) { review = false }
        return
    }
    selected?.takeIf { it in changes }?.let { change ->
        val source by produceState("读取中…", change) { value = vm.evidence(change) }
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("整理依据") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { Text(source) }
        }, confirmButton = { TextButton(onClick = { selected = null }) { Text("返回") } })
        return
    }
    val runs = remember(changes) { changes.groupBy { it.runId } }
    val dates = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    MemoryHistoryDialog(status, sessions, content = {
        item { TextButton(onClick = { review = true }) { Text("回顾选定的历史对话") } }
        runs.values.forEach { entries ->
            item { Text(dates.format(Date(entries.first().at)), style = MaterialTheme.typography.labelMedium) }
            items(entries.size) { index ->
                val change = entries[index]
                val section = if (change.category == MemoryCategory.PROFILE.name) "用户画像" else "综合记忆"
                Text(section + " / " + change.file + " · " + change.operation)
                if (change.summary.isNotBlank()) Text(change.summary, style = MaterialTheme.typography.bodySmall)
                if (change.sourceMessage.isNotEmpty() || change.sourceFile.isNotEmpty()) {
                    TextButton(onClick = { selected = change }) { Text("查看依据") }
                }
            }
        }
    }, onOpenSession = onOpenSession, onDismiss = onDismiss)
}
