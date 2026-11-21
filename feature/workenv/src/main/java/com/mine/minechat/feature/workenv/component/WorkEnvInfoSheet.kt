package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvDetailUiState
import com.mine.minechat.core.designsystem.component.formatFileSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 本文件私有格式（页面级不进 theme/Dimens）
private val createdAtFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

// 详情弹层（配置页左圆入口）：原设置页签精简版——基本信息 + 能力档案两卡组；
// 能力各项只报「正常/不正常」（ABI 为身份信息保持原值），不再展开版本明细。
@Composable
internal fun WorkEnvInfoSheet(
    uiState: WorkEnvDetailUiState,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.spacingL)
                .padding(bottom = Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            Text(
                text = uiState.name.ifBlank { stringResource(R.string.workenv_detail_title) },
                style = MaterialTheme.typography.titleMedium,
            )
            WorkEnvInfoGroup(uiState)
            WorkEnvCapabilityGroup(uiState)
        }
    }
}

// 基本信息：ID / 创建时间 / 文件数 / 占用。
@Composable
private fun WorkEnvInfoGroup(uiState: WorkEnvDetailUiState) {
    CardGroup(title = { Text(stringResource(R.string.workenv_info_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.workenv_info_id)) },
            supportingContent = { Text(uiState.envId) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_info_created)) },
            supportingContent = { Text(formatCreatedAt(uiState.createdAt)) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_info_files)) },
            supportingContent = { Text(uiState.stats.fileCount.toString()) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_info_size)) },
            supportingContent = { Text(formatFileSize(uiState.stats.totalBytes)) },
        )
    }
}

// 能力档案：搜索引擎 / ABI / busybox / jq / Shell / Linux 镜像——检测项只报正常/不正常。
@Composable
private fun WorkEnvCapabilityGroup(uiState: WorkEnvDetailUiState) {
    val capability = uiState.capability
    CardGroup(title = { Text(stringResource(R.string.workenv_capability_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_engine)) },
            supportingContent = { WorkEnvCheckText(capability?.ripgrep) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_abi)) },
            supportingContent = { Text(capability?.abi ?: "-") },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_busybox)) },
            supportingContent = { WorkEnvCheckText(capability?.busybox) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_jq)) },
            supportingContent = { WorkEnvCheckText(capability?.jq) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_shell)) },
            supportingContent = { WorkEnvCheckText(capability?.proot) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_rootfs)) },
            supportingContent = {
                // rootfsStatus 现取字符串：「未适配」= 本机 ABI 无可用镜像；空 = 未加载
                val ok = capability?.rootfsStatus?.takeIf { it.isNotBlank() }?.let { !it.startsWith("未适配") }
                WorkEnvCheckText(ok)
            },
        )
    }
}

// 检测项文本：null = 未加载 "-"；正常 = secondary、不正常 = danger。
@Composable
private fun WorkEnvCheckText(ok: Boolean?) {
    if (ok == null) {
        Text("-")
    } else {
        Text(
            text = stringResource(
                if (ok) R.string.workenv_cap_normal else R.string.workenv_cap_abnormal,
            ),
            color = if (ok) {
                MaterialTheme.textColors.secondary
            } else {
                MaterialTheme.textColors.danger
            },
        )
    }
}

private fun formatCreatedAt(millis: Long): String =
    if (millis <= 0L) "-" else createdAtFormat.format(Date(millis))

@Preview(showBackground = true)
@Composable
private fun WorkEnvInfoSheetPreview() {
    MineChatTheme {
        WorkEnvInfoSheet(
            uiState = WorkEnvDetailUiState(
                envId = "6f1c2a3e-8b7d-4c11-9e2f-0a5b6c7d8e9f",
                name = "测试区",
                createdAt = System.currentTimeMillis(),
                stats = WorkEnvStats(fileCount = 3, totalBytes = 45 * 1024),
                capability = WorkEnvCapability(
                    abi = "arm64-v8a",
                    ripgrep = true,
                    busybox = true,
                    jq = true,
                    toybox = false,
                    proot = true,
                    rootfsStatus = "Alpine Linux 3.24.2（aarch64）（按工作区安装）",
                ),
            ),
            onDismiss = {},
        )
    }
}
