package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.tools.R
import org.koin.androidx.compose.koinViewModel

/**
 * Hanime1 工具设置页：Cookie 配置（被 Cloudflare 拦截时粘贴浏览器整串 Cookie）。
 * 入口 = 本地工具 → Hanime1 详情右上角设置按钮；以后该组的工具级配置都往本页加。
 */
@Composable
fun HanimeSettingsScreen(
    viewModel: HanimeSettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val cookie by viewModel.cookie.collectAsStateWithLifecycle()
    HanimeSettingsContent(cookie = cookie, onBack = onBack, onCookieChange = viewModel::onCookieChange)
}

@Composable
private fun HanimeSettingsContent(
    cookie: String,
    onBack: () -> Unit,
    onCookieChange: (String) -> Unit,
) {
    SettingsPage(title = stringResource(R.string.tools_hanime_settings_title), onBack = onBack) {
        CardGroup(title = { Text(stringResource(R.string.tools_hanime_settings_cookie_section)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.tools_hanime_settings_cookie_label)) },
                supportingContent = {
                    Column {
                        Text(
                            text = stringResource(R.string.tools_hanime_settings_cookie_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CursorFollowTextField(
                            value = cookie,
                            onValueChange = onCookieChange,
                            label = stringResource(R.string.tools_hanime_settings_cookie_label),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = Dimens.spacingS),
                            minLines = 3,
                            maxLines = 8,
                        )
                    }
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HanimeSettingsPreview() {
    MineChatTheme {
        HanimeSettingsContent(cookie = "", onBack = {}, onCookieChange = {})
    }
}
