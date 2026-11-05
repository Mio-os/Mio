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

// 系统提示词子页（简单路线）：单一系统提示词框，即时 upsert，无外层滚动（滚动全在框内）。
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
        // Box 持约束（键盘上方剩余高度），框随内容长高至多 10 行，滚动全在框内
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
