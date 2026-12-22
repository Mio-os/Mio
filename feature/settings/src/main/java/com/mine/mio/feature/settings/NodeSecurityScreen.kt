package com.mine.mio.feature.settings

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.feature.settings.component.NodeSecurityPasswordCard
import com.mine.mio.feature.settings.component.NodeSecuritySessionsCard
import com.mine.mio.feature.settings.component.NodeSecurityTokensCard
import com.mine.mio.feature.settings.component.NodeSecurityTotpSection
import com.mine.mio.feature.settings.component.NodeSecurityUnlockCard
import org.koin.androidx.compose.koinViewModel

@Composable
fun NodeSecurityScreen(
    viewModel: NodeSecurityViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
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
        Toast.makeText(context, copiedHint, Toast.LENGTH_SHORT).show()
    }

    SettingsPage(
        title = stringResource(R.string.settings_node_security),
        onBack = onBack,
    ) {
        val status = uiState.status
        val isManagedLocal = uiState.activeNodeId == LOCAL_SERVER_NODE_ID ||
            status?.principalKind == "sidecar" ||
            (status != null && !status.authRequired && !status.setupRequired && !status.webMode)

        CardGroup(title = { Text("当前节点认证概况") }) {
            item(
                headlineContent = {
                    Text(
                        when {
                            uiState.loading -> "正在读取节点安全状态…"
                            status == null -> "暂未连接节点安全服务"
                            isManagedLocal -> "${status.nodeName.ifBlank { "本机内核" }} · 本机受管模式"
                            status.setupRequired -> "${status.nodeName.ifBlank { "当前节点" }} · 待初始化管理员"
                            else -> "${status.nodeName.ifBlank { "当前节点" }} · 管理员 ${status.adminUsername ?: "已设置"}"
                        },
                    )
                },
                supportingContent = {
                    val totpDesc = if (status?.totpEnabled == true) "二步验证：已开启" else "二步验证：未开启"
                    val modeDesc = when {
                        isManagedLocal -> "仅绑定本机回环并自动轮换进程令牌"
                        uiState.adminUnlocked -> "安全中心已解锁（15 分钟内存态）"
                        else -> "需验证管理员身份后管理令牌与会话"
                    }
                    Text("$totpDesc · $modeDesc")
                },
                trailingContent = {
                    if (uiState.adminUnlocked && !isManagedLocal) {
                        OutlinedButton(onClick = viewModel::lockAdminSession, enabled = !uiState.busy) {
                            Text("锁定")
                        }
                    } else {
                        OutlinedButton(onClick = viewModel::refresh, enabled = !uiState.busy) {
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
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                )
            }
            if (!uiState.notice.isNullOrBlank()) {
                item(
                    headlineContent = {
                        Text(
                            text = uiState.notice.orEmpty(),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }
        }

        key(uiState.activeNodeId) {
            if (isManagedLocal) {
                CardGroup(title = { Text("本机单进程节点说明") }) {
                    item(
                        headlineContent = { Text("当前节点由本机客户端直接托管") },
                        supportingContent = {
                            Text("连接令牌请在「服务器节点」页管理；切换至独立部署或云端 Mio Server 节点后，可在此初始化管理员账号、签发多把设备 API 令牌、踢下线网页设备及管理二步验证。")
                        },
                    )
                }
            } else if (status != null && !uiState.adminUnlocked) {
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
