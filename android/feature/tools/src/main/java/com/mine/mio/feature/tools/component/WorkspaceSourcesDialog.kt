package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.workspace.WorkspaceInstructionNotice.Reason
import com.mine.mio.feature.tools.R
import com.mine.mio.feature.tools.SessionLocalToolsViewModel.WorkspaceSources
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 工作区发现来源只读详情底抽屉（遵循 ui-rules §2.2：只读属性统一走 ModalBottomSheet + SheetDetailSection）。
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceSourcesDialog(sources: WorkspaceSources, onDismiss: () -> Unit) {
    MioModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = MaterialTheme.mioBaselines.pageSideInset)
                .padding(bottom = MaterialTheme.mioSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
        ) {
            Text(
                text = stringResource(R.string.tools_workspace_sources),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.textColors.primary,
            )
            if (sources.instructions.isEmpty() && sources.skills.isEmpty() && sources.notices.isEmpty()) {
                EmptyStateHint(
                    text = stringResource(R.string.tools_workspace_sources_empty),
                    scrollable = false,
                )
            } else {
                if (sources.instructions.isNotEmpty()) {
                    SheetDetailSection(title = "指令文件") {
                        sources.instructions.forEach { (file, enabled) ->
                            Text(
                                text = if (enabled) file else stringResource(R.string.tools_workspace_source_inactive, file),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (enabled) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary,
                            )
                        }
                    }
                }
                if (sources.skills.isNotEmpty()) {
                    SheetDetailSection(title = "工作区技能") {
                        sources.skills.forEach { skillPath ->
                            Text(
                                text = skillPath,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.textColors.primary,
                            )
                        }
                    }
                }
                if (sources.notices.isNotEmpty()) {
                    SheetDetailSection(title = "发现提示") {
                        sources.notices.forEach { notice ->
                            val label = when (notice.reason) {
                                Reason.OVERRIDDEN -> R.string.tools_workspace_source_overridden
                                Reason.UNREADABLE -> R.string.tools_workspace_source_unreadable
                                Reason.IMPORT_LIMIT -> R.string.tools_workspace_source_limit
                            }
                            Text(
                                text = stringResource(label, notice.path),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.textColors.secondary,
                            )
                        }
                    }
                }
            }
        }
    }
}
