package com.mine.mio.feature.chat.message.parts

import androidx.a2ui.compose.runtime.A2uiComponentScope
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.LocalListAnchor

// [Mio patch] A2UI 卡片 TextField 渲染器（2026-11-14）——替换官方 MaterialA2uiBasicCatalogV1TextField。
// 理由：卡片里的输入框必须与全 App 同一件（`EditorTextField` 派发单行/多行），否则卡内框圆角 4dp、
// label 样式、配色都与别处不一致，且多行框拿不到限高内滚 + 光标跟随。
// 语义照官方（反汇编核过）：variant → 行数/键盘/遮蔽；checks 与 validationRegexp → 错误态。
// ⚠ 官方不用 `a2uiAccessibility`（Kotlin internal，跨模块不可用），无障碍描述在此自绘。
// 淘汰条件：官方把 TextField 渲染器改成可注入样式 ⇒ 整文件删除 + 撤 basicCatalog 那一行。

// 多行变体的行数区间（官方 LongText 用默认多行口径；此处 3~12 = 公共编辑器统一值）
private const val A2uiLongTextMinLines = 3
private const val A2uiLongTextMaxLines = 12

internal object MioA2uiTextField : A2uiBasicCatalogV1.TextField {

    @Composable
    override fun A2uiComponentScope.TypedContent(
        label: String,
        value: String?,
        variant: A2uiBasicCatalogV1.TextField.Variant,
        validationRegexp: String?,
        onValueChange: (String) -> Unit,
        enabled: Boolean,
        accessibility: A2uiBasicCatalogV1.AccessibilityAttributes?,
        checks: List<A2uiBasicCatalogV1.CheckRule>,
        modifier: Modifier,
    ) {
        // 外部值回灌（模型 updateDataModel 改值 / 卡片重建）：本地草稿跟手，外部变了才跟
        val external = value.orEmpty()
        var draft by remember { mutableStateOf(external) }
        LaunchedEffect(external) { if (external != draft) draft = external }
        var focused by remember { mutableStateOf(false) }
        val anchor = LocalListAnchor.current

        val longText = variant == A2uiBasicCatalogV1.TextField.Variant.LongText
        val error = a2uiFieldError(draft, checks) {
            validationRegexp?.let { pattern -> remember(pattern) { Regex(pattern) } }
        }

        EditorTextField(
            label = label.ifBlank { null },
            value = draft,
            onValueChange = {
                draft = it
                onValueChange(it)
            },
            modifier = modifier
                .accessibilityModifier(accessibility)
                .fillMaxWidth()
                .onFocusChanged {
                    if (it.hasFocus && !focused) anchor?.enterReading()
                    focused = it.hasFocus
                },
            minLines = if (longText) A2uiLongTextMinLines else 1,
            maxLines = if (longText) A2uiLongTextMaxLines else 1,
            enabled = enabled,
            keyboardType = a2uiKeyboardType(variant),
            visualTransformation = if (variant == A2uiBasicCatalogV1.TextField.Variant.Obscured) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            isError = error != null,
            supportingText = error,
            labelStyle = MaterialTheme.typography.bodySmall,
        )
    }
}

// 键盘类型（官方同位）：number = 数字、obscured = 密码（无自动纠错）、其余文本
internal fun a2uiKeyboardType(variant: A2uiBasicCatalogV1.TextField.Variant): KeyboardType = when (variant) {
    A2uiBasicCatalogV1.TextField.Variant.Number -> KeyboardType.Number
    A2uiBasicCatalogV1.TextField.Variant.Obscured -> KeyboardType.Password
    else -> KeyboardType.Text
}

// 错误文案（纯函数，JVM 可测）：先看 checks 首条失败，再看 validationRegexp 不匹配。
// 空文本不报校验错（官方同位：length > 0 才判 regexp）。
internal inline fun a2uiFieldError(
    text: String,
    checks: List<A2uiBasicCatalogV1.CheckRule>,
    validationPattern: () -> Regex?,
): String? {
    checks.firstOrNull { !it.condition }?.let { return it.message }
    if (text.isNotEmpty() && validationPattern()?.matches(text) == false) {
        return "格式不正确"
    }
    return null
}

@Preview(showBackground = true)
@Composable
private fun A2uiTextFieldPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EditorTextField(label = "短文本（SingleLine）", value = "示例", onValueChange = {})
            EditorTextField(
                label = "长文本（LongText）",
                value = "多行输入，随内容长高到 12 行封顶后框内滚动",
                onValueChange = {},
                minLines = A2uiLongTextMinLines,
                maxLines = A2uiLongTextMaxLines,
            )
        }
    }
}
