package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.NodeApiToken
import com.mine.mio.core.model.NodeAuthSession
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioTextButton

@Composable
internal fun NodeSecurityTokensCard(
    tokens: List<NodeApiToken>,
    createdTokenPlain: String?,
    busy: Boolean,
    formResetNonce: Int,
    onCreateToken: (name: String, currentPassword: String, expiresInDays: Int?) -> Unit,
    onRevokeToken: (id: String) -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
    onDismissCreatedToken: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var expiryDays by remember { mutableStateOf<Int?>(null) }
    var pendingRevokeToken by remember { mutableStateOf<NodeApiToken?>(null) }

    LaunchedEffect(formResetNonce) {
        if (formResetNonce > 0) {
            name = ""
            password = ""
        }
    }

    CardGroup(title = { Text("API 令牌 (PAT)") }) {
        if (!createdTokenPlain.isNullOrBlank()) {
            item(
                headlineContent = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs),
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                    ) {
                        Text(
                            text = "新令牌（仅展示一次，请妥善保存）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.styleColors.colorScheme.primary,
                        )
                        Text(
                            text = createdTokenPlain,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MaterialTheme.mioCodeFontFamily),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                            MioButton(onClick = { onCopyText("mio_pat", createdTokenPlain) }) { Text("复制令牌") }
                            MioOutlinedButton(onClick = onDismissCreatedToken) { Text("我已保存") }
                        }
                    }
                },
            )
        }
        item(
            headlineContent = {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                ) {
                    EditorTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = "设备名称",
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    EditorTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = "确认管理员密码",
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                    ) {
                        listOf(null to "永不过期", 30 to "30 天", 90 to "90 天", 365 to "1 年").forEach { (days, label) ->
                            MioChip(
                                selected = expiryDays == days,
                                onClick = { expiryDays = days },
                                enabled = !busy,
                                label = { Text(label) },
                            )
                        }
                    }
                    MioButton(
                        onClick = { onCreateToken(name, password, expiryDays) },
                        enabled = !busy && name.isNotBlank() && password.isNotEmpty(),
                    ) { Text("签发新令牌") }
                }
            },
        )
        if (tokens.isEmpty()) {
            item(headlineContent = { Text("暂无") })
        } else {
            tokens.forEach { tok ->
                val displayPrefix = tok.prefix.trimEnd('…', '.')
                item(
                    headlineContent = { Text("${tok.name} · ${displayPrefix}…") },
                    supportingContent = {
                        val last = tok.lastUsedAt?.let { "最近使用 ${formatDateTime(it)}" } ?: "尚未使用"
                        val exp = tok.expiresAt?.let { " · 到期 ${formatDateTime(it)}" } ?: " · 永不过期"
                        Text("$last$exp")
                    },
                    trailingContent = {
                        MioTextButton(onClick = { pendingRevokeToken = tok }, enabled = !busy) { Text("吊销") }
                    },
                )
            }
        }
    }

    pendingRevokeToken?.let { tok ->
        ConfirmDialog(
            title = "吊销设备令牌？",
            message = "吊销「${tok.name}」后，使用该令牌的设备将立即断开连接，其他设备不受影响。",
            confirmLabel = "确认吊销",
            confirmColor = MaterialTheme.styleColors.colorScheme.error,
            onDismiss = { pendingRevokeToken = null },
            onConfirm = {
                pendingRevokeToken = null
                onRevokeToken(tok.id)
            },
        )
    }
}

@Composable
internal fun NodeSecuritySessionsCard(
    sessions: List<NodeAuthSession>,
    busy: Boolean,
    onRevokeSession: (id: String) -> Unit,
    onRevokeAll: () -> Unit,
) {
    var pendingRevokeSession by remember { mutableStateOf<NodeAuthSession?>(null) }
    var confirmRevokeAll by remember { mutableStateOf(false) }

    CardGroup(title = { Text("已登录设备") }) {
        if (sessions.isEmpty()) {
            item(headlineContent = { Text("暂无") })
        } else {
            sessions.forEach { sess ->
                item(
                    headlineContent = {
                        Text(
                            if (sess.current) {
                                "${sess.label.ifBlank { "当前会话" }}（本会话）"
                            } else {
                                sess.label.ifBlank { "网页设备" }
                            },
                        )
                    },
                    supportingContent = {
                        Text("${sess.ipAddr.ifBlank { "-" }} · 活跃于 ${formatDateTime(sess.lastSeenAt)}")
                    },
                    trailingContent = {
                        MioTextButton(onClick = { pendingRevokeSession = sess }, enabled = !busy) {
                            Text(if (sess.current) "退出当前" else "踢下线")
                        }
                    },
                )
            }
            item(
                headlineContent = { Text("下线全部设备") },
                trailingContent = {
                    MioOutlinedButton(onClick = { confirmRevokeAll = true }, enabled = !busy) { Text("全部下线") }
                },
            )
        }
    }

    pendingRevokeSession?.let { sess ->
        ConfirmDialog(
            title = if (sess.current) "退出当前管理会话？" else "下线该设备会话？",
            message = if (sess.current) {
                "退出后当前安全中心将立即锁定，需要重新输入管理员账号密码。"
            } else {
                "确定将「${sess.label.ifBlank { "网页设备" }}」强制踢下线？"
            },
            confirmLabel = if (sess.current) "确认退出" else "踢下线",
            confirmColor = MaterialTheme.styleColors.colorScheme.error,
            onDismiss = { pendingRevokeSession = null },
            onConfirm = {
                pendingRevokeSession = null
                onRevokeSession(sess.id)
            },
        )
    }

    if (confirmRevokeAll) {
        ConfirmDialog(
            title = "下线全部已登录设备？",
            message = "将立即吊销本节点上的全部网页会话与当前管理员会话（不影响 API 设备连接令牌）。",
            confirmLabel = "全部下线",
            confirmColor = MaterialTheme.styleColors.colorScheme.error,
            onDismiss = { confirmRevokeAll = false },
            onConfirm = {
                confirmRevokeAll = false
                onRevokeAll()
            },
        )
    }
}

private fun formatDateTime(epochMs: Long): String {
    if (epochMs <= 0L) return "-"
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    return fmt.format(Date(epochMs))
}
