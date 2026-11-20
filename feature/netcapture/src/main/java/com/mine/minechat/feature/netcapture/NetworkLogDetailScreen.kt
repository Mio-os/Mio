package com.mine.minechat.feature.netcapture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.model.NetworkLogEntry
import com.mine.minechat.feature.netcapture.component.NetworkLogDetailContent
import org.koin.androidx.compose.koinViewModel

// 请求详情子页：只持 VM 注入与路由参数，内容在 NetworkLogDetailContent。
// fallback = 列表页快照（点击瞬间随路由送入）：VM 流未到场时首帧直渲——首帧即终态，流到场即接管。
@Composable
fun NetworkLogDetailScreen(
    entryId: String,
    fallback: NetworkLogEntry? = null,
    viewModel: NetworkLogDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(entryId) { viewModel.load(entryId) }
    // 只读页无输入框：渲染路径合并即可（VM 流到场接管；快照 id 对不上路由即弃用）
    val shown = remember(uiState, fallback, entryId) {
        if (uiState.loadedId != entryId && fallback != null && fallback.id == entryId) {
            uiState.copy(entry = fallback)
        } else {
            uiState
        }
    }
    val body = remember(entryId, viewModel) { viewModel.bodySession(entryId) }
    NetworkLogDetailContent(uiState = shown, body = body, onBack = onBack)
}