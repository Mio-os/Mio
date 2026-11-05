package com.mine.minechat.feature.assistant

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.mine.minechat.core.domain.prompt.card.CharacterCardJsonParser
import com.mine.minechat.core.domain.prompt.card.ParsedCharacterCard

// 角色卡导入文件选择器：返回以 mime 为参的启动函数，解析成功走 onParsed、失败走 onFailed。
@Composable
internal fun rememberCardImportLauncher(
    onParsed: (ParsedCharacterCard) -> Unit,
    onFailed: () -> Unit,
): (String) -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runCatching {
                val resolver = context.contentResolver
                // 文件显示名（解析器判格式用）；取不到则逐级回落
                val fileName = resolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (column >= 0) cursor.getString(column) else null
                    } else null
                } ?: uri.lastPathSegment ?: "card.json"
                val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("无法读取文件")
                CharacterCardJsonParser.parse(fileName, bytes)
            }.onSuccess(onParsed).onFailure { onFailed() }
        }
    }
    return { mime -> launcher.launch(mime) }
}
