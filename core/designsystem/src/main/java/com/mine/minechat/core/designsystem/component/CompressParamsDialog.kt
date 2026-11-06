package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors

// 上下文压缩弹窗的文案槽（文案留在各 feature 的 strings，组件不持业务词）；
// compressNowLabel / modelRequiredNote 非空才出现「立即压缩」支
data class CompressDialogLabels(
    val title: String,
    val ratioLabel: String,
    val keepLabel: String,
    val doneLabel: String,
    val requiredError: String,
    val rangeErrorFormat: String,
    val compressNowLabel: String? = null,
    val modelRequiredNote: String? = null,
)

// 上下文压缩弹窗：①压缩比 ②保留比例两个数字框；
// 两框都合法（可解析 + 落区间）才回传，任一非法则标红不写库；区间由调用方给
@Composable
fun CompressParamsDialog(
    labels: CompressDialogLabels,
    ratioValue: Int,
    keepPercent: Int,
    ratioRange: IntRange,
    keepRange: IntRange,
    onParamsChange: (ratioValue: Int, keepPercent: Int) -> Unit,
    onDismiss: () -> Unit,
    compressNowEnabled: Boolean = true,
    onCompressNow: (() -> Unit)? = null,
) {
    var ratioText by remember(ratioValue) { mutableStateOf(ratioValue.toString()) }
    var keepText by remember(keepPercent) { mutableStateOf(keepPercent.toString()) }
    val ratioError = fieldError(ratioText, ratioRange, labels)
    val keepError = fieldError(keepText, keepRange, labels)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(labels.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                CompressIntField(
                    label = labels.ratioLabel,
                    value = ratioText,
                    error = ratioError,
                    onValueChange = {
                        ratioText = it
                        commitCompress(ratioText, keepText, ratioRange, keepRange, onParamsChange)
                    },
                )
                CompressIntField(
                    label = labels.keepLabel,
                    value = keepText,
                    error = keepError,
                    onValueChange = {
                        keepText = it
                        commitCompress(ratioText, keepText, ratioRange, keepRange, onParamsChange)
                    },
                )
                val note = labels.modelRequiredNote
                if (note != null && !compressNowEnabled) {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.danger,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(labels.doneLabel) }
        },
        dismissButton = if (labels.compressNowLabel != null && onCompressNow != null) {
            {
                TextButton(
                    onClick = {
                        onCompressNow()
                        onDismiss()
                    },
                    // 任一框非法 ⇒ 屏上的值与库里的值不是一回事，此时压缩会用「看不见的旧值」，故禁用
                    enabled = compressNowEnabled && ratioError == null && keepError == null,
                ) {
                    Text(labels.compressNowLabel)
                }
            }
        } else {
            null
        },
    )
}
// 必填数字输入框：error 非空时标红并显示报错
@Composable
private fun CompressIntField(
    label: String,
    value: String,
    error: String?,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.filter { c -> c in '0'..'9' }) },
        label = { Text(label) },
        supportingText = if (error != null) { { Text(error) } } else null,
        isError = error != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

// 报错口径：空 = 必填报错；能解析但越界 = 区间报错
private fun fieldError(text: String, range: IntRange, labels: CompressDialogLabels): String? {
    val parsed = text.toIntOrNull() ?: return labels.requiredError
    return if (parsed in range) null else String.format(labels.rangeErrorFormat, range.first, range.last)
}

// 两项都合法才回传（缺一即静默不动库）
private fun commitCompress(
    ratioText: String,
    keepText: String,
    ratioRange: IntRange,
    keepRange: IntRange,
    onParamsChange: (Int, Int) -> Unit,
) {
    val ratio = ratioText.toIntOrNull()?.takeIf { it in ratioRange } ?: return
    val keep = keepText.toIntOrNull()?.takeIf { it in keepRange } ?: return
    onParamsChange(ratio, keep)
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun CompressParamsDialogPreview() {
    MineChatTheme {
        CompressParamsDialog(
            labels = CompressDialogLabels(
                title = "上下文压缩",
                ratioLabel = "压缩比",
                keepLabel = "保留比例",
                doneLabel = "完成",
                requiredError = "必填",
                rangeErrorFormat = "需在 %1\$d–%2\$d 之间",
            ),
            ratioValue = 30,
            keepPercent = 40,
            ratioRange = 2..100,
            keepRange = 5..90,
            onParamsChange = { _, _ -> },
            onDismiss = {},
        )
    }
}
