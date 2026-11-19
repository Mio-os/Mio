package com.mine.minechat.feature.creation

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.domain.generation.ComfyImageJobs
import org.koin.compose.koinInject
import kotlinx.coroutines.launch

@Composable internal fun ComfyImageTaskList() {
    val jobs = koinInject<ComfyImageJobs>()
    val rows by jobs.jobs.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    rows.filter { it.owner=="library" && it.state!="已保存" }.forEach {
        Text("图片任务 · "+it.state+" "+it.detail)
        if (it.state=="已暂停") TextButton(onClick={scope.launch { jobs.resume(it.id,"library") }}) {Text("继续查询")}
    }
}
