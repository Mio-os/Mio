package com.mine.mio.feature.container.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ContainerCapability
import com.mine.mio.core.model.ContainerStats
import com.mine.mio.feature.container.R
import com.mine.mio.feature.container.ContainerDetailUiState
import com.mine.mio.core.designsystem.component.formatFileSize
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.theme.mioSpacing

// 线程安全且随系统时区动态生效的日期格式化器
private val createdAtFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

// 详情弹层（配置页左圆入口）：原设置页签精简版——基本信息 + 能力档案两卡组；
// 能力各项只报「正常/不正常」（ABI 为身份信息保持原值），不再展开版本明细。
@Composable
internal fun ContainerInfoSheet(
    uiState: ContainerDetailUiState,
    onDismiss: () -> Unit,
) {
    MioModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MaterialTheme.mioSpacing.l)
                .padding(bottom = MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
        ) {
            Text(
                text = uiState.name.ifBlank { stringResource(R.string.container_detail_title) },
                style = MaterialTheme.typography.titleMedium,
            )
            ContainerInfoGroup(uiState)
            ContainerCapabilityGroup(uiState)
        }
    }
}

// 基本信息：ID / 创建时间 / 文件数 / 占用。
@Composable
private fun ContainerInfoGroup(uiState: ContainerDetailUiState) {
    CardGroup(title = { Text(stringResource(R.string.container_info_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.container_info_id)) },
            supportingContent = { Text(uiState.envId) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.container_info_created)) },
            supportingContent = { Text(formatCreatedAt(uiState.createdAt)) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.container_info_files)) },
            supportingContent = { Text(uiState.stats.fileCount.toString()) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.container_info_size)) },
            supportingContent = { Text(formatFileSize(uiState.stats.totalBytes)) },
        )
    }
}

// 能力档案：搜索引擎 / ABI / Shell / Linux 镜像——检测项只报正常/不正常。
@Composable
private fun ContainerCapabilityGroup(uiState: ContainerDetailUiState) {
    val capability = uiState.capability
    CardGroup(title = { Text(stringResource(R.string.container_capability_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.container_cap_engine)) },
            supportingContent = { ContainerCheckText(capability?.ripgrep) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.container_cap_abi)) },
            supportingContent = { Text(capability?.abi ?: "-") },
        )
        item(
            headlineContent = { Text(stringResource(R.string.container_cap_shell)) },
            supportingContent = { ContainerCheckText(capability?.proot) },
        )
        if (capability?.supportsContainer != false) {
            item(
                headlineContent = { Text(stringResource(R.string.container_cap_rootfs)) },
                supportingContent = {
                    // rootfsStatus 现取字符串：「未适配」= 本机 ABI 无可用镜像；空 = 未加载
                    val ok = capability?.rootfsStatus?.takeIf { it.isNotBlank() }?.let { !it.startsWith("未适配") }
                    ContainerCheckText(ok)
                },
            )
        }
    }
}

// 检测项文本：null = 未加载 "-"；正常 = secondary、不正常 = danger。
@Composable
private fun ContainerCheckText(ok: Boolean?) {
    if (ok == null) {
        Text("-")
    } else {
        Text(
            text = stringResource(
                if (ok) R.string.container_cap_normal else R.string.container_cap_abnormal,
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
    if (millis <= 0L) "-" else createdAtFormatter.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

@Preview(showBackground = true)
@Composable
private fun ContainerInfoSheetPreview() {
    MioTheme {
        ContainerInfoSheet(
            uiState = ContainerDetailUiState(
                envId = "6f1c2a3e-8b7d-4c11-9e2f-0a5b6c7d8e9f",
                name = "测试区",
                createdAt = System.currentTimeMillis(),
                stats = ContainerStats(fileCount = 3, totalBytes = 45 * 1024),
                capability = ContainerCapability(
                    abi = "arm64-v8a",
                    ripgrep = true,
                    toybox = false,
                    proot = true,
                    rootfsStatus = "Alpine Linux 3.24.2（aarch64）（按工作区安装）",
                ),
            ),
            onDismiss = {},
        )
    }
}
