package com.mine.minechat.feature.netcapture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.netcapture.component.NetworkLogDetailContent
import org.koin.androidx.compose.koinViewModel

/**
 * 请求详情子页（原底部弹层已整件删除）：方法/URL/请求头/请求体/响应体四页签 + 顶栏右上角导出。
 * 只持 VM 注入与路由参数，内容全在 [NetworkLogDetailContent]。
 */
@Composable
fun NetworkLogDetailScreen(
    entryId: String,
    viewModel: NetworkLogDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(entryId) { viewModel.load(entryId) }
    NetworkLogDetailContent(uiState = uiState, onBack = onBack)
}