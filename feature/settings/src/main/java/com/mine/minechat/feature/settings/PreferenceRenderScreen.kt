package com.mine.minechat.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.settings.R
import com.mine.minechat.feature.settings.component.preferenceSwitch
import org.koin.androidx.compose.koinViewModel

/** 偏好·渲染子页：Markdown / 公式 / 正文 HTML / 图表（Mermaid）/ 代码块 HTML——五门全已接线（T8：后两门 = 富内容渲染 A/B 类路由门）。 */
@Composable
fun PreferenceRenderScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PreferenceRenderScreenContent(
        markdown = uiState.markdown,
        latex = uiState.latex,
        mermaid = uiState.mermaid,
        html = uiState.html,
        richHtml = uiState.richHtml,
        onBack = onBack,
        onMarkdownToggle = viewModel::onMarkdownToggle,
        onLatexToggle = viewModel::onLatexToggle,
        onMermaidToggle = viewModel::onMermaidToggle,
        onHtmlToggle = viewModel::onHtmlToggle,
        onRichHtmlToggle = viewModel::onRichHtmlToggle,
    )
}

@Composable
private fun PreferenceRenderScreenContent(
    markdown: Boolean,
    latex: Boolean,
    mermaid: Boolean,
    html: Boolean,
    richHtml: Boolean,
    onBack: () -> Unit,
    onMarkdownToggle: (Boolean) -> Unit,
    onLatexToggle: (Boolean) -> Unit,
    onMermaidToggle: (Boolean) -> Unit,
    onHtmlToggle: (Boolean) -> Unit,
    onRichHtmlToggle: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_render),
        onBack = onBack,
    ) {
        CardGroup {
            preferenceSwitch(R.string.settings_item_markdown, R.string.settings_item_markdown_desc, markdown, onMarkdownToggle)
            preferenceSwitch(R.string.settings_item_latex, R.string.settings_item_latex_desc, latex, onLatexToggle)
            preferenceSwitch(R.string.settings_item_mermaid, R.string.settings_item_mermaid_desc, mermaid, onMermaidToggle)
            preferenceSwitch(R.string.settings_item_html, R.string.settings_item_html_desc, html, onHtmlToggle)
            preferenceSwitch(R.string.settings_item_rich_html, R.string.settings_item_rich_html_desc, richHtml, onRichHtmlToggle)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PreferenceRenderScreenPreview() {
    MineChatTheme {
        PreferenceRenderScreenContent(
            markdown = true,
            latex = false,
            mermaid = false,
            html = false,
            richHtml = false,
            onBack = {},
            onMarkdownToggle = {},
            onLatexToggle = {},
            onMermaidToggle = {},
            onHtmlToggle = {},
            onRichHtmlToggle = {},
        )
    }
}