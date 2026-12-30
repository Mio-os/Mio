package com.mine.mio.feature.settings.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.NodeTotpSetup
import kotlin.math.floor
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioTextButton

private val TotpQrCodeSize = 188.dp

/** 离线二维码原生 Compose 画布（像素边界对齐渲染服务端 ISO 18004 矩阵，零外网依赖）。 */
@Composable
private fun OfflineQrCanvas(
    size: Int,
    modules: List<Int>,
    modifier: Modifier = Modifier,
) {
    val quiet = 4
    Canvas(
        modifier = modifier
            .size(TotpQrCodeSize)
            .clip(MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.mediumCorner)),
    ) {
        drawRect(color = Color.White) // optical-color: ISO/IEC 18004 QR quiet-zone white optical background
        if (size !in 1..177 || modules.size < size * size) return@Canvas
        val total = size + quiet * 2
        val cell = this.size.minDimension / total.toFloat()
        for (r in 0 until size) {
            val top = floor((r + quiet) * cell)
            val bottom = floor((r + quiet + 1) * cell)
            val height = (bottom - top).coerceAtLeast(1f)
            for (c in 0 until size) {
                if (modules[r * size + c] != 0) {
                    val left = floor((c + quiet) * cell)
                    val right = floor((c + quiet + 1) * cell)
                    val width = (right - left).coerceAtLeast(1f)
                    drawRect(
                        color = Color.Black, // optical-color: ISO/IEC 18004 QR module black optical foreground
                        topLeft = Offset(left, top),
                        size = Size(width, height),
                    )
                }
            }
        }
    }
}

@Composable
internal fun NodeSecurityTotpSection(
    totpEnabled: Boolean,
    remainingRecoveryCodes: Int,
    pendingSetup: NodeTotpSetup?,
    recoveryCodes: List<String>,
    busy: Boolean,
    formResetNonce: Int,
    onBeginSetup: (currentPassword: String) -> Unit,
    onEnableTotp: (code: String) -> Unit,
    onDisableTotp: (currentPassword: String, code: String) -> Unit,
    onRegenerateRecoveryCodes: (currentPassword: String, code: String) -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
    onDismissRecoveryCodes: () -> Unit,
) {
    var setupPassword by remember { mutableStateOf("") }
    var enableCode by remember { mutableStateOf("") }
    var actionMode by remember { mutableStateOf("none") }
    var actionPassword by remember { mutableStateOf("") }
    var actionCode by remember { mutableStateOf("") }

    LaunchedEffect(formResetNonce) {
        if (formResetNonce > 0) {
            setupPassword = ""
            enableCode = ""
            actionMode = "none"
            actionPassword = ""
            actionCode = ""
        }
    }

    CardGroup(title = { Text("二步验证 (TOTP)") }) {
        item(
            headlineContent = {
                Text(
                    if (totpEnabled) {
                        "已开启 · 剩余恢复码 $remainingRecoveryCodes / 8"
                    } else {
                        "未开启"
                    },
                )
            },
        )

        if (recoveryCodes.isNotEmpty()) {
            item(
                headlineContent = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs),
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                    ) {
                        Text(
                            text = "应急恢复码（仅展示一次，请妥善保存）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.styleColors.colorScheme.primary,
                        )
                        Text(
                            text = recoveryCodes.joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MaterialTheme.mioCodeFontFamily),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                            MioButton(onClick = { onCopyText("mio_recovery_codes", recoveryCodes.joinToString("\n")) }) {
                                Text("复制全部")
                            }
                            MioOutlinedButton(onClick = onDismissRecoveryCodes) { Text("我已保存") }
                        }
                    }
                },
            )
        }

        if (!totpEnabled && pendingSetup == null) {
            item(
                headlineContent = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs),
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                    ) {
                        EditorTextField(
                            value = setupPassword,
                            onValueChange = { setupPassword = it },
                            label = "确认当前管理员密码",
                            enabled = !busy,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MioButton(
                            onClick = { onBeginSetup(setupPassword) },
                            enabled = !busy && setupPassword.isNotEmpty(),
                        ) { Text("生成绑定二维码") }
                    }
                },
            )
        }

        if (pendingSetup != null) {
            item(
                headlineContent = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs),
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                    ) {
                        OfflineQrCanvas(size = pendingSetup.qrSize, modules = pendingSetup.qrModules)
                        Text(
                            text = "手动密钥：${pendingSetup.secretBase32}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MaterialTheme.mioCodeFontFamily),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                            MioOutlinedButton(onClick = { onCopyText("mio_totp_secret", pendingSetup.secretBase32) }) {
                                Text("复制密钥")
                            }
                            MioOutlinedButton(onClick = { onCopyText("mio_totp_uri", pendingSetup.otpauthUri) }) {
                                Text("复制 URI")
                            }
                        }
                        EditorTextField(
                            value = enableCode,
                            onValueChange = { enableCode = it },
                            label = "输入验证器 6 位动态码以激活",
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MioButton(
                            onClick = { onEnableTotp(enableCode) },
                            enabled = !busy && enableCode.isNotBlank(),
                        ) { Text("确认并开启二步验证") }
                    }
                },
            )
        }

        if (totpEnabled) {
            item(
                headlineContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                        MioOutlinedButton(
                            onClick = {
                                actionMode = if (actionMode == "regen") "none" else "regen"
                                actionPassword = ""
                                actionCode = ""
                            },
                            enabled = !busy,
                        ) { Text("重置恢复码") }
                        MioTextButton(
                            onClick = {
                                actionMode = if (actionMode == "disable") "none" else "disable"
                                actionPassword = ""
                                actionCode = ""
                            },
                            enabled = !busy,
                        ) { Text("停用二步验证") }
                    }
                },
            )
            if (actionMode != "none") {
                item(
                    headlineContent = {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = Dimens.spacingXs),
                            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                        ) {
                            EditorTextField(
                                value = actionPassword,
                                onValueChange = { actionPassword = it },
                                label = "当前管理员密码",
                                enabled = !busy,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            EditorTextField(
                                value = actionCode,
                                onValueChange = { actionCode = it },
                                label = if (actionMode == "disable") "6 位动态码或应急恢复码" else "当前 6 位动态码",
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                                MioButton(
                                    onClick = {
                                        if (actionMode == "disable") {
                                            onDisableTotp(actionPassword, actionCode)
                                        } else {
                                            onRegenerateRecoveryCodes(actionPassword, actionCode)
                                        }
                                    },
                                    enabled = !busy && actionPassword.isNotEmpty() && actionCode.isNotBlank(),
                                ) { Text(if (actionMode == "disable") "确认停用" else "确认重置") }
                                MioOutlinedButton(
                                    onClick = {
                                        actionMode = "none"
                                        actionPassword = ""
                                        actionCode = ""
                                    },
                                    enabled = !busy,
                                ) { Text("取消") }
                            }
                        }
                    },
                )
            }
        }
    }
}
