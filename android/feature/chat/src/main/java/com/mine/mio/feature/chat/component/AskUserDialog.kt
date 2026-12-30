package com.mine.mio.feature.chat.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.QuestionOption
import com.mine.mio.feature.chat.R
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioTextButton

// 本文件私有尺寸（页面级不进 theme/Dimens）
private val optionsMaxHeight = 260.dp
private val titleIconSize = 20.dp

// 模型提问弹窗（#72 M4 ask_user_question）：消费 QuestionBus 挂卡队首——
// 单选 = 点选项即回；多选 = chip 勾选 + 确认；恒带自填框（选项外答案走这里）。
// 不许 dismiss：必须作答（与审批弹窗同律——挂起的工具在等）。
@Composable
internal fun AskUserDialog(
    question: PendingQuestion,
    onAnswer: (String) -> Unit,
) {
    var custom by remember(question.id) { mutableStateOf("") }
    var selected by remember(question.id) { mutableStateOf(setOf<String>()) }

    MioAlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChatTask),
                    contentDescription = null,
                    modifier = Modifier.size(titleIconSize),
                )
                Text(
                    text = question.header?.takeIf { it.isNotBlank() } ?: stringResource(R.string.chat_ask_user_title),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
                modifier = Modifier
                    .heightIn(max = optionsMaxHeight)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectionContainer { Text(question.question, style = MaterialTheme.typography.bodyMedium) }
                if (question.multiSelect) {
                    // 多选：chip 勾选 + 确认；带说明的选项在 chip 下补一行小字
                    question.options.forEach { option ->
                        Column {
                            MioChip(
                                selected = option.label in selected,
                                onClick = {
                                    selected = if (option.label in selected) selected - option.label else selected + option.label
                                },
                                label = {
                                    Text(
                                        text = option.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                            option.description?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    // 单选：点选项即回；带说明的选项在按钮内补一行小字
                    question.options.forEach { option ->
                        MioTextButton(
                            onClick = { onAnswer(option.label) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column {
                                Text(option.label)
                                option.description?.let {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                EditorTextField(
                    label = null,
                    value = custom,
                    onValueChange = { custom = it },
                    placeholder = stringResource(R.string.chat_ask_user_custom_hint),
                )
            }
        },
        confirmButton = {
            MioTextButton(
                onClick = {
                    val answer = custom.trim()
                        .ifEmpty { if (question.multiSelect) selected.joinToString("、") else "" }
                    if (answer.isNotEmpty()) onAnswer(answer)
                },
            ) { Text(stringResource(R.string.chat_ask_user_confirm)) }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun AskUserDialogSinglePreview() {
    MioTheme {
        AskUserDialog(
            question = PendingQuestion(
                id = "q1",
                question = "数据导出用哪种格式？",
                options = listOf(
                    QuestionOption("JSON（结构化）", "字段完整，可再导入"),
                    QuestionOption("CSV（表格）"),
                    QuestionOption("Markdown（可读）"),
                ),
                multiSelect = false,
                createdAt = 0L,
            ),
            onAnswer = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AskUserDialogMultiPreview() {
    MioTheme {
        AskUserDialog(
            question = PendingQuestion(
                id = "q2",
                question = "报表要包含哪些板块？",
                options = listOf("日活", "留存", "付费", "崩溃率").map { QuestionOption(it) },
                multiSelect = true,
                createdAt = 0L,
                header = "报表板块",
            ),
            onAnswer = {},
        )
    }
}