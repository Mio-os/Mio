package com.mine.minechat.feature.assistant

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.koin.androidx.compose.koinViewModel

/**
 * 系统提示词子页（提示工程·简单路线）：只有一个系统提示词输入框。
 * 「助手级简单提示设计」——区别于角色卡路线（描述/开场白等角色字段），这里仅一份直填的系统提示词。
 * 即时 upsert，无保存按钮。
 *
 * **本页没有外层滚动**（2026-10-02 空态统一批迁回 SettingsPage 骨架，但 `contentScrollable = false`）：
 * 骨架 Column 只传约束（fillMaxSize + imePadding + 页边距），输入框限高 3~10 行（[CursorFollowTextField]，
 * 随内容生长、到顶后框内滚 + 光标跟随），「键盘上方剩余高度」作为约束传给框——键盘弹出时约束变小、
 * 框随之变矮，超出部分全在框内部滚。只有框内这一套滚动系统，就没有「外层滚不动/钳制」的问题——
 * 之前三版顶不起来全是栽在双滚动系统（外层估滚）上，此不变量不因迁骨架而破。
 */
@Composable
fun AssistantSystemPromptScreen(
    assistantId: String,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    val a = assistant
    SettingsPage(
        title = stringResource(R.string.assistant_simple_prompt),
        onBack = onBack,
        contentScrollable = false,
    ) {
        // Box 持约束（骨架已给 imePadding + 页边距 = 键盘上方剩余高度），框按内容长高至多 10 行，
        // 键盘弹出时约束变小、框随之变矮——滚动全在框内，无需读键盘高度
        Box(modifier = Modifier.fillMaxSize()) {
            if (a != null) {
                CursorFollowTextField(
                    value = a.systemPrompt,
                    onValueChange = viewModel::onSystemPromptChange,
                    label = stringResource(R.string.assistant_system_prompt_label),
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 10,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantSystemPromptPreview() {
    MineChatTheme {
        CursorFollowTextField(
            value = "你是一个乐于助人的助手。",
            onValueChange = {},
            label = "系统提示词",
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            maxLines = 10,
        )
    }
}
