package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.NodeAuthStatus

@Composable
internal fun NodeSecurityUnlockCard(
    status: NodeAuthStatus,
    totpChallengeToken: String?,
    busy: Boolean,
    formResetNonce: Int,
    onSetupAdmin: (username: String, password: String, setupCode: String) -> Unit,
    onUnlockAdmin: (username: String, password: String) -> Unit,
    onVerifyTotp: (code: String) -> Unit,
    onCancelTotp: () -> Unit,
) {
    var username by remember(status.adminUsername) { mutableStateOf(status.adminUsername.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var setupCode by remember { mutableStateOf("") }
    var totpCode by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(formResetNonce) {
        if (formResetNonce > 0) {
            password = ""
            confirmPassword = ""
            setupCode = ""
            totpCode = ""
            localError = null
        }
    }

    val title = when {
        status.setupRequired -> "首次部署 · 初始化节点管理员"
        totpChallengeToken != null -> "二步验证（TOTP / 恢复码）"
        else -> "解锁节点安全中心"
    }

    val setupSubmitBlocked = status.setupRequired && (
        confirmPassword.isEmpty() || (status.requiresSetupCode && setupCode.isBlank())
    )

    CardGroup(title = { Text(title) }) {
        item(
            headlineContent = {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                ) {
                    if (totpChallengeToken != null) {
                        Text(
                            text = "该节点已启用身份验证器，请输入 6 位动态码或一次性应急恢复码。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = totpCode,
                            onValueChange = { totpCode = it; localError = null },
                            label = { Text("6 位动态码或恢复码") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                            Button(
                                onClick = { onVerifyTotp(totpCode) },
                                enabled = !busy && totpCode.isNotBlank(),
                            ) { Text("验证并解锁") }
                            OutlinedButton(
                                onClick = {
                                    totpCode = ""
                                    localError = null
                                    onCancelTotp()
                                },
                                enabled = !busy,
                            ) { Text("返回") }
                        }
                    } else {
                        Text(
                            text = if (status.setupRequired) {
                                "为当前节点创建独立的网页管理员账号（与客户端 API 令牌分离）。"
                            } else {
                                "管理 API 令牌、网页会话与密码需验证管理员身份（验证后 15 分钟有效，仅存于内存）。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it; localError = null },
                            label = { Text("管理员用户名") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it; localError = null },
                            label = { Text(if (status.setupRequired) "管理员密码（至少 8 位）" else "管理员密码") },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (status.setupRequired) {
                            OutlinedTextField(
                                value = confirmPassword,
                                onValueChange = { confirmPassword = it; localError = null },
                                label = { Text("确认密码") },
                                singleLine = true,
                                enabled = !busy,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (status.requiresSetupCode) {
                                OutlinedTextField(
                                    value = setupCode,
                                    onValueChange = { setupCode = it; localError = null },
                                    label = { Text("服务端终端一次性引导码") },
                                    singleLine = true,
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        if (localError != null) {
                            Text(
                                text = localError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Button(
                            onClick = {
                                if (status.setupRequired) {
                                    if (password != confirmPassword) {
                                        localError = "两次输入的密码不一致"
                                        return@Button
                                    }
                                    if (status.requiresSetupCode && setupCode.isBlank()) {
                                        localError = "请输入服务端终端打印的一次性引导码"
                                        return@Button
                                    }
                                    onSetupAdmin(username, password, setupCode)
                                } else {
                                    onUnlockAdmin(username, password)
                                }
                            },
                            enabled = !busy && username.isNotBlank() && password.isNotEmpty() && !setupSubmitBlocked,
                        ) {
                            Text(if (status.setupRequired) "创建并解锁" else "验证并解锁")
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun NodeSecurityPasswordCard(
    busy: Boolean,
    formResetNonce: Int,
    onChangePassword: (currentPassword: String, newPassword: String, revokeOthers: Boolean) -> Unit,
) {
    var currentPwd by remember { mutableStateOf("") }
    var newPwd by remember { mutableStateOf("") }
    var confirmPwd by remember { mutableStateOf("") }
    var revokeOthers by remember { mutableStateOf(true) }
    var localError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(formResetNonce) {
        if (formResetNonce > 0) {
            currentPwd = ""
            newPwd = ""
            confirmPwd = ""
            localError = null
        }
    }

    CardGroup(title = { Text("修改管理员密码") }) {
        item(
            headlineContent = {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                ) {
                    OutlinedTextField(
                        value = currentPwd,
                        onValueChange = { currentPwd = it; localError = null },
                        label = { Text("当前密码") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newPwd,
                        onValueChange = { newPwd = it; localError = null },
                        label = { Text("新密码（至少 8 位）") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = confirmPwd,
                        onValueChange = { confirmPwd = it; localError = null },
                        label = { Text("确认新密码") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (localError != null) {
                        Text(
                            text = localError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Button(
                        onClick = {
                            if (newPwd.length < 8) {
                                localError = "新密码至少 8 位"
                                return@Button
                            }
                            if (newPwd != confirmPwd) {
                                localError = "两次输入的新密码不一致"
                                return@Button
                            }
                            onChangePassword(currentPwd, newPwd, revokeOthers)
                        },
                        enabled = !busy && currentPwd.isNotEmpty() && newPwd.isNotEmpty() && confirmPwd.isNotEmpty(),
                    ) { Text("保存新密码") }
                }
            },
        )
        item(
            headlineContent = { Text("同时下线其他已登录网页设备") },
            trailingContent = {
                Switch(
                    checked = revokeOthers,
                    onCheckedChange = { revokeOthers = it },
                    enabled = !busy,
                )
            },
        )
    }
}
