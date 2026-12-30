package com.mine.mio.feature.settings

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.feature.settings.component.NodeSecurityPasswordCard
import com.mine.mio.feature.settings.component.NodeSecuritySessionsCard
import com.mine.mio.feature.settings.component.NodeSecurityTokensCard
import com.mine.mio.feature.settings.component.NodeSecurityTotpSection
import com.mine.mio.feature.settings.component.NodeSecurityUnlockCard
import org.koin.androidx.compose.koinViewModel
import com.mine.mio.core.designsystem.component.MioOutlinedButton

@Composable
fun NodeSecurityScreen(
    viewModel: NodeSecurityViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = rememberAppSnackbarState()
    val copiedHint = stringResource(R.string.settings_local_server_copied)
    fun copySensitiveText(label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(label, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        snackbar.show(copiedHint, AppSnackbarType.Success)
    }

    SettingsPage(
        title = stringResource(R.string.settings_node_security),
        onBack = onBack,
    ) {
        val status = uiState.status
        val isManagedLocal = uiState.activeNodeId == LOCAL_SERVER_NODE_ID ||
            status?.principalKind == "sidecar" ||
            (status != null && !status.authRequired && !status.setupRequired && !status.webMode)

        CardGroup(title = { Text("节点认证") }) {
            item(
                headlineContent = {
                    Text(
                        when {
                            uiState.loading -> "加载中…"
                            status == null -> "未连接"
                            isManagedLocal -> "${status.nodeName.ifBlank { "本机内核" }} · 本机受管"
                            status.setupRequired -> "${status.nodeName.ifBlank { "当前节点" }} · 待初始化"
                            else -> "${status.nodeName.ifBlank { "当前节点" }} · ${status.adminUsername ?: "管理员"}"
                        },
                    )
                },
                supportingContent = {
                    val text = when {
                        isManagedLocal -> "无独立认证"
                        else -> {
                            val totp = if (status?.totpEnabled == true) "二步验证：已开启" else "二步验证：未开启"
                            val lock = if (uiState.adminUnlocked) "已解锁" else "未解锁"
                            "$totp · $lock"
                        }
                    }
                    Text(text)
                },
                trailingContent = {
                    if (uiState.adminUnlocked && !isManagedLocal) {
                        MioOutlinedButton(onClick = viewModel::lockAdminSession, enabled = !uiState.busy) {
                            Text("锁定")
                        }
                    } else {
                        MioOutlinedButton(onClick = viewModel::refresh, enabled = !uiState.busy) {
                            Text("刷新")
                        }
                    }
                },
            )
            if (!uiState.error.isNullOrBlank()) {
                item(
                    headlineContent = {
                        Text(
                            text = uiState.error.orEmpty(),
                            color = MaterialTheme.styleColors.colorScheme.error,
                        )
                    },
                )
            }
            if (!uiState.notice.isNullOrBlank()) {
                item(
                    headlineContent = {
                        Text(
                            text = uiState.notice.orEmpty(),
                            color = MaterialTheme.styleColors.colorScheme.primary,
                        )
                    },
                )
            }
        }

        key(uiState.activeNodeId) {
            if (!isManagedLocal && status != null && !uiState.adminUnlocked) {
                NodeSecurityUnlockCard(
                    status = status,
                    totpChallengeToken = uiState.totpChallengeToken,
                    busy = uiState.busy,
                    formResetNonce = uiState.unlockFormNonce,
                    onSetupAdmin = viewModel::setupAdmin,
                    onUnlockAdmin = viewModel::unlockAdmin,
                    onVerifyTotp = viewModel::verifyTotpChallenge,
                    onCancelTotp = viewModel::cancelTotpChallenge,
                )
            }

            if (!isManagedLocal && uiState.adminUnlocked) {
                NodeSecurityTotpSection(
                    totpEnabled = status?.totpEnabled == true,
                    remainingRecoveryCodes = uiState.remainingRecoveryCodes,
                    pendingSetup = uiState.totpPendingSetup,
                    recoveryCodes = uiState.recoveryCodes,
                    busy = uiState.busy,
                    formResetNonce = uiState.totpFormNonce,
                    onBeginSetup = viewModel::beginTotpSetup,
                    onEnableTotp = viewModel::enableTotp,
                    onDisableTotp = viewModel::disableTotp,
                    onRegenerateRecoveryCodes = viewModel::regenerateRecoveryCodes,
                    onCopyText = ::copySensitiveText,
                    onDismissRecoveryCodes = viewModel::dismissRecoveryCodes,
                )
                NodeSecurityTokensCard(
                    tokens = uiState.tokens,
                    createdTokenPlain = uiState.createdTokenPlain,
                    busy = uiState.busy,
                    formResetNonce = uiState.tokenFormNonce,
                    onCreateToken = viewModel::createApiToken,
                    onRevokeToken = viewModel::revokeApiToken,
                    onCopyText = ::copySensitiveText,
                    onDismissCreatedToken = viewModel::dismissCreatedToken,
                )
                NodeSecuritySessionsCard(
                    sessions = uiState.sessions,
                    busy = uiState.busy,
                    onRevokeSession = viewModel::revokeSession,
                    onRevokeAll = viewModel::revokeAllSessions,
                )
                NodeSecurityPasswordCard(
                    busy = uiState.busy,
                    formResetNonce = uiState.passwordFormNonce,
                    onChangePassword = viewModel::changePassword,
                )
            }
        }
    }
}
