package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvDetailUiState
import com.mine.minechat.feature.workenv.formatWorkEnvBytes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 本文件私有尺寸与格式（页面级不进 theme/Dimens）
private val dataIconSize = 20.dp
private val createdAtFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

// 设置页签（页签内自持滚动）：名称 + 基本信息 / 能力档案 / 数据三组气泡。
// 能力档案 = Probe 真探测结果的只读展示。
@Composable
internal fun WorkEnvSettingsTab(
    uiState: WorkEnvDetailUiState,
    onNameChange: (String) -> Unit,
    onExportClick: () -> Unit,
    onDeleteEnvClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        EditorTextField(
            label = stringResource(R.string.workenv_name_label),
            value = uiState.name,
            onValueChange = onNameChange,
        )
        WorkEnvInfoGroup(uiState)
        WorkEnvCapabilityGroup(uiState)
        WorkEnvDataGroup(
            onExportClick = onExportClick,
            onDeleteEnvClick = onDeleteEnvClick,
            modifier = Modifier.padding(bottom = Dimens.spacingM),
        )
    }
}

// 基本信息：ID / 创建时间 / 文件数 / 占用。
@Composable
private fun WorkEnvInfoGroup(uiState: WorkEnvDetailUiState) {
    CardGroup(title = { Text(stringResource(R.string.workenv_settings_info)) }) {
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
            supportingContent = { Text(formatWorkEnvBytes(uiState.stats.totalBytes)) },
        )
    }
}

// 能力档案：搜索引擎 / ABI / 组件在场状态 + Probe 摘要（只读展示）。
@Composable
private fun WorkEnvCapabilityGroup(uiState: WorkEnvDetailUiState) {
    val capability = uiState.capability
    CardGroup(title = { Text(stringResource(R.string.workenv_settings_capability)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_engine)) },
            supportingContent = {
                Text(
                    stringResource(
                        if (capability?.ripgrep == true) {
                            R.string.workenv_cap_engine_ripgrep
                        } else {
                            R.string.workenv_cap_engine_kotlin
                        },
                    ),
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_abi)) },
            supportingContent = { Text(capability?.abi ?: "-") },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_busybox)) },
            supportingContent = { WorkEnvPresenceText(capability?.busybox) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_jq)) },
            supportingContent = { WorkEnvPresenceText(capability?.jq) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_shell)) },
            supportingContent = {
                Text(
                    stringResource(
                        if (capability?.proot == true) {
                            R.string.workenv_cap_shell_ok
                        } else {
                            R.string.workenv_cap_shell_missing
                        },
                    ),
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.workenv_cap_rootfs)) },
            supportingContent = {
                Text(capability?.rootfsStatus?.takeIf { it.isNotBlank() } ?: "-")
            },
        )
        val detail = capability?.detail.orEmpty()
        if (detail.isNotBlank()) {
            item(headlineContent = { Text(detail, style = MaterialTheme.typography.bodySmall) })
        }
    }
}

// 在场/缺席活状态文本（capability 未加载 = "-"）。
@Composable
private fun WorkEnvPresenceText(present: Boolean?) {
    if (present == null) {
        Text("-")
    } else {
        Text(
            stringResource(
                if (present) R.string.workenv_cap_present else R.string.workenv_cap_absent,
            ),
            color = if (present) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.error
            },
        )
    }
}

// 数据：导出整包 zip + 删除工作环境（error 色，确认后回退）。
@Composable
private fun WorkEnvDataGroup(
    onExportClick: () -> Unit,
    onDeleteEnvClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.workenv_settings_data)) }) {
        item(
            onClick = onExportClick,
            headlineContent = { Text(stringResource(R.string.workenv_export)) },
            leadingContent = {
                Icon(
                    imageVector = AppIcons.Workenv_Export,
                    contentDescription = null,
                    modifier = Modifier.size(dataIconSize),
                )
            },
        )
        item(
            onClick = onDeleteEnvClick,
            headlineContent = {
                Text(
                    text = stringResource(R.string.workenv_delete_env),
                    color = MaterialTheme.textColors.danger,
                )
            },
        )
    }
}

private fun formatCreatedAt(millis: Long): String =
    if (millis <= 0L) "-" else createdAtFormat.format(Date(millis))

@Preview(showBackground = true)
@Composable
private fun WorkEnvSettingsTabPreview() {
    MineChatTheme {
        WorkEnvSettingsTab(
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
                    detail = "ripgrep 15.2.0 · proot 5.1.107.92",
                    proot = true,
                    rootfsStatus = "已安装（Alpine 3.20.3）",
                ),
            ),
            onNameChange = {},
            onExportClick = {},
            onDeleteEnvClick = {},
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
        )
    }
}
