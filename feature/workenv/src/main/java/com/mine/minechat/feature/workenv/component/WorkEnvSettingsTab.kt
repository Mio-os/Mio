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

/**
 * 设置页签（页签内自持滚动，宿主给 weight(1f)）：**名称（2026-10-07 自顶部共享 Header
 * 迁入第一位——本页签 = 元数据总管，预设批二 / 知识库配置页签同款语义）** +
 * 基本信息 / 能力档案 / 数据三组气泡。
 * 能力档案 = Probe 真探测结果的只读展示：搜索引擎 ripgrep（内置）或 Kotlin（回退）；
 * busybox / jq / Shell（proot）/ Linux 镜像四行 M2 起为活状态（镜像行 = probe.get() 现取摘要，
 * 不进缓存 ⇒ 装卸后重进页即翻新 = **默认容器**状态）；rootfs 绑定行 M3 起可点弹单选选择器
 * （跟随默认 / 各登记容器；悬空 = error 色提示重绑）。
 */
@Composable
internal fun WorkEnvSettingsTab(
    uiState: WorkEnvDetailUiState,
    onNameChange: (String) -> Unit,
    onRootfsBindClick: () -> Unit,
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
        WorkEnvCapabilityGroup(uiState, onRootfsBindClick)
        WorkEnvDataGroup(
            onExportClick = onExportClick,
            onDeleteEnvClick = onDeleteEnvClick,
            modifier = Modifier.padding(bottom = Dimens.spacingM),
        )
    }
}

/** 基本信息：ID / 创建时间 / 文件数 / 占用。 */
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

/** 能力档案：搜索引擎 + ABI + M2 灰显三项 + Probe 人读摘要（可空）+ 容器绑定行（M3 可点弹选择器）。 */
@Composable
private fun WorkEnvCapabilityGroup(uiState: WorkEnvDetailUiState, onRootfsBindClick: () -> Unit) {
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
        item(
            onClick = onRootfsBindClick,
            headlineContent = { Text(stringResource(R.string.workenv_cap_rootfs_bind)) },
            supportingContent = {
                val bindName = uiState.rootfsBindName
                when {
                    uiState.rootfsBindMissing -> Text(
                        stringResource(R.string.workenv_container_bind_missing),
                        color = MaterialTheme.colorScheme.error,
                    )
                    bindName == null -> Text(stringResource(R.string.workenv_container_bind_default))
                    else -> Text(bindName)
                }
            },
        )
        val detail = capability?.detail.orEmpty()
        if (detail.isNotBlank()) {
            item(headlineContent = { Text(detail, style = MaterialTheme.typography.bodySmall) })
        }
    }
}

/** 在场/缺席活状态文本（busybox / jq 两行共用；capability 未加载 = "-"）。 */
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

/** 数据：导出整包 zip（两段式 SAF）+ 删除工作环境（error 色，确认后详情页回退）。 */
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
                    color = MaterialTheme.colorScheme.error,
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
            onRootfsBindClick = {},
            onExportClick = {},
            onDeleteEnvClick = {},
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
        )
    }
}
