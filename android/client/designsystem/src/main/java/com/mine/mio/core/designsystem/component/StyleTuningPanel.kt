package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.model.StyleTuningValue

/**
 * 声明式通用 UI 风格微调面板唯一 A 类门面：
 * 100% 派发至 `LocalMioStyleKit.current.compositeRenderer.StyleTuningPanel`。
 */
@Composable
fun StyleTuningPanel(
    schema: StyleTuningSchema,
    values: Map<String, StyleTuningValue>,
    onValueChange: (key: String, value: StyleTuningValue) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "风格参数微调",
) {
    LocalMioStyleKit.current.compositeRenderer.StyleTuningPanel(
        schema = schema,
        values = values,
        onValueChange = onValueChange,
        onReset = onReset,
        modifier = modifier,
        title = title,
    )
}
