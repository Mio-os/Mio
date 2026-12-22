package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.NodeApiToken
import com.mine.mio.core.model.NodeAuthSession
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

    CardGroup(title = { Text("设备 API 连接令牌（PAT · 仅存哈希）") }) {
        if (!createdTokenPlain.isNullOrBlank()) {
            item(
                headlineContent = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs),
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                    ) {
                        Text(
                            text = "一次性令牌明文（关闭后无法再次查看）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = createdTokenPlain,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                            Button(onClick = { onCopyText("mio_pat", createdTokenPlain) }) { Text("复制令牌") }
                            OutlinedButton(onClick = onDismissCreatedToken) { Text("我已保存") }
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
                    Text(
                        text = "仅供 Android / PC / 脚本通过请求头连接节点，严禁用于网页登录或安全中心操作。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("设备名称（例如：我的主力机）") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("确认管理员密码") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                        listOf(null to "永不过期", 30 to "30 天", 90 to "90 天", 365 to "1 年").forEach { (days, label) ->
                            FilterChip(
                                selected = expiryDays == days,
                                onClick = { expiryDays = days },
                                enabled = !busy,
                                label = { Text(label) },
                            )
                        }
                    }
                    Button(
                        onClick = { onCreateToken(name, password, expiryDays) },
                        enabled = !busy && name.isNotBlank() && password.isNotEmpty(),
                    ) { Text("签发新令牌") }
                }
            },
        )
        if (tokens.isEmpty()) {
            item(
                headlineContent = { Text("暂无") },
                supportingContent = { Text("尚未签发任何设备 API 连接令牌") },
            )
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
                        TextButton(onClick = { pendingRevokeToken = tok }, enabled = !busy) { Text("吊销") }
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
            confirmColor = MaterialTheme.colorScheme.error,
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

    CardGroup(title = { Text("已登录网页设备（持久化会话）") }) {
        if (sessions.isEmpty()) {
            item(
                headlineContent = { Text("暂无") },
                supportingContent = { Text("当前没有活跃的网页会话") },
            )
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
                        TextButton(onClick = { pendingRevokeSession = sess }, enabled = !busy) {
                            Text(if (sess.current) "退出当前" else "踢下线")
                        }
                    },
                )
            }
            item(
                headlineContent = { Text("紧急下线全部设备") },
                supportingContent = { Text("立即吊销所有已登录网页会话及当前管理会话") },
                trailingContent = {
                    OutlinedButton(onClick = { confirmRevokeAll = true }, enabled = !busy) { Text("全部下线") }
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
            confirmColor = MaterialTheme.colorScheme.error,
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
            confirmColor = MaterialTheme.colorScheme.error,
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
