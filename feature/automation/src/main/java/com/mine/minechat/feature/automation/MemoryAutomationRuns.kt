package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.model.*
import org.koin.androidx.compose.koinViewModel

private val historyHeight = 360.dp

@Composable
internal fun MemoryAutomationRuns(task: AutomationTask, vm: MemoryAutomationRunsViewModel = koinViewModel()) {
    var show by remember(task.id) { mutableStateOf(false) }
    val running by vm.running.collectAsStateWithLifecycle()
    TextButton(onClick = { vm.run(task.id); show = true }, enabled = task.enabled && !running) {
        Text(if (running) "正在整理" else "立即运行")
    }
    TextButton(onClick = { show = true }) { Text("查看各会话结果") }
    if (!show) return
    val entries by remember(task.id) { vm.latest(task.id) }.collectAsStateWithLifecycle(emptyList())
    AlertDialog(onDismissRequest = { show = false }, title = { Text("各会话最近一次结果") }, text = {
        LazyColumn(Modifier.heightIn(max = historyHeight)) {
            if (entries.isEmpty()) item { Text(if (running) "正在整理" else "暂无运行记录") }
            items(entries, key = { it.first.id }) { (run, title) ->
                val status = when (run.status) {
                    AutomationRunStatus.COMPLETED -> "已完成"
                    AutomationRunStatus.RUNNING -> "运行中"
                    AutomationRunStatus.SKIPPED -> "已跳过"
                    AutomationRunStatus.FAILED -> "失败"
                }
                Text(listOf(title, status, run.error.orEmpty()).filter(String::isNotBlank).joinToString(" · "))
                if (run.status == AutomationRunStatus.FAILED && run.sessionId != null) {
                    TextButton(onClick = { vm.run(task.id, run.sessionId) }, enabled = task.enabled && !running) { Text("重试本会话") }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { show = false }) { Text("关闭") } })
}
