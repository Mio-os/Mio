package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.WorkspaceHooksStatus
import com.mine.mio.core.model.formatSandboxBackendLabel
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.mioSpacing

// 会话绑定页「安全沙箱与代码快照」分区：单会话覆盖严格 OS 沙箱、断网策略、自动代码快照及撤销工作区钩子信任。
@Composable
internal fun SessionSandboxSection(
    config: SessionConfig?,
    hasSandboxCap: Boolean,
    sandboxBackend: String?,
    sandboxReady: Boolean,
    hooksStatus: WorkspaceHooksStatus?,
    revokingHooks: Boolean,
    projectSkills: List<ProjectSkillStatus> = emptyList(),
    busySkillPath: String? = null,
    onSandboxModeChange: (Boolean) -> Unit,
    onSandboxNetworkChange: (Boolean) -> Unit,
    onAutoCheckpointsChange: (Boolean) -> Unit,
    onRevokeHooks: () -> Unit,
    onTrustProjectSkill: (ProjectSkillStatus) -> Unit = {},
    onRevokeProjectSkill: (ProjectSkillStatus) -> Unit = {},
) {
    val strictOn = config?.sandboxMode.equals("strict", ignoreCase = true)
    val allowNet = !config?.sandboxNetwork.equals("deny", ignoreCase = true)
    val autoCp = config?.autoCheckpoints == true
    val backendDesc = sandboxBackend?.takeIf(String::isNotBlank)?.let {
        "${formatSandboxBackendLabel(it)} · ${if (sandboxReady) "就绪" else "未就绪"}"
    }

    CardGroup(title = { Text("安全沙箱与代码快照") }) {
        if (hasSandboxCap) {
            item(
                onClick = { onSandboxModeChange(!strictOn) },
                headlineContent = { Text("严格 OS 沙箱（Strict）") },
                supportingContent = {
                    Text(
                        text = buildString {
                            append("文件工具锁死工作区根目录，Shell 走系统隔离底座")
                            if (backendDesc != null) append("（$backendDesc）")
                        },
                        color = if (strictOn && backendDesc != null && !sandboxReady) {
                            MaterialTheme.textColors.danger
                        } else {
                            MaterialTheme.textColors.secondary
                        },
                    )
                },
                trailingContent = { MioSwitch(checked = strictOn, onCheckedChange = onSandboxModeChange) },
            )
            if (strictOn) {
                item(
                    onClick = { onSandboxNetworkChange(!allowNet) },
                    headlineContent = { Text("沙箱内允许联网") },
                    supportingContent = { Text("关闭后将在支持的 OS 沙箱中断开子进程网络") },
                    trailingContent = { MioSwitch(checked = allowNet, onCheckedChange = onSandboxNetworkChange) },
                )
            }
        }
        item(
            onClick = { onAutoCheckpointsChange(!autoCp) },
            headlineContent = { Text("回合自动代码快照") },
            supportingContent = { Text("改文件前自动拍 Shadow-Git 快照，可在后台中心一键回滚") },
            trailingContent = { MioSwitch(checked = autoCp, onCheckedChange = onAutoCheckpointsChange) },
        )
        if (hooksStatus?.exists == true) {
            item(
                headlineContent = { Text("工作区钩子 (.mio/hooks.json)") },
                supportingContent = {
                    Text(
                        text = buildString {
                            append(if (hooksStatus.trusted) "已信任" else "未信任 · 已拦截")
                            append(" · ${hooksStatus.hooks.size} 条规则")
                            hooksStatus.sha256?.take(10)?.let { append(" · SHA $it") }
                        },
                        color = if (hooksStatus.trusted) {
                            MaterialTheme.textColors.secondary
                        } else {
                            MaterialTheme.textColors.danger
                        },
                    )
                },
                trailingContent = if (hooksStatus.trusted) {
                    {
                        MioTextButton(onClick = onRevokeHooks, enabled = !revokingHooks) {
                            Text(
                                text = if (revokingHooks) "撤销中…" else "撤销信任",
                                color = MaterialTheme.textColors.danger,
                            )
                        }
                    }
                } else {
                    null
                },
            )
        }
        projectSkills.forEach { skill ->
            val busy = busySkillPath == skill.relPath
            val stateLabel = when {
                skill.trusted -> "已信任"
                skill.isTampered -> "已变更 · 已拦截"
                else -> "未信任 · 已拦截"
            }
            item(
                headlineContent = { Text("项目技能 · ${skill.name.ifBlank { skill.dirRelPath }}") },
                supportingContent = {
                    Text(
                        text = buildString {
                            append(stateLabel)
                            if (skill.relPath.isNotBlank()) append(" · ${skill.relPath}")
                            if (skill.sha256.isNotBlank()) append(" · SHA ${skill.sha256.take(10)}")
                        },
                        color = if (skill.trusted) {
                            MaterialTheme.textColors.secondary
                        } else {
                            MaterialTheme.textColors.danger
                        },
                    )
                },
                trailingContent = {
                    if (skill.trusted) {
                        MioTextButton(onClick = { onRevokeProjectSkill(skill) }, enabled = busySkillPath == null) {
                            Text(
                                text = if (busy) "撤销中…" else "撤销信任",
                                color = MaterialTheme.textColors.danger,
                            )
                        }
                    } else {
                        MioTextButton(onClick = { onTrustProjectSkill(skill) }, enabled = busySkillPath == null) {
                            Text(text = if (busy) "信任中…" else "审核信任")
                        }
                    }
                },
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun SessionSandboxSectionPreview() {
    MioTheme {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
        ) {
            SessionSandboxSection(
                config = SessionConfig(sandboxMode = "strict", autoCheckpoints = true),
                hasSandboxCap = true,
                sandboxBackend = "android-proot",
                sandboxReady = true,
                hooksStatus = WorkspaceHooksStatus(
                    workspaceId = "ws-1",
                    exists = true,
                    trusted = true,
                    sha256 = "abcdef1234567890",
                ),
                revokingHooks = false,
                onSandboxModeChange = {},
                onSandboxNetworkChange = {},
                onAutoCheckpointsChange = {},
                onRevokeHooks = {},
            )
        }
    }
}
