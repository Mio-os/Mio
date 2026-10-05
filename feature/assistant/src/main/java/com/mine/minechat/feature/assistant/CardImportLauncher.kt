package com.mine.minechat.feature.assistant

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.mine.minechat.core.domain.prompt.card.CharacterCardJsonParser
import com.mine.minechat.core.domain.prompt.card.ParsedCharacterCard

/**
 * 角色卡导入文件选择器（GetContent 单选：PNG 卡图或 JSON 卡，解析器按扩展名/魔数
 * 自动识别格式）。返回以 mime 为参的启动函数（新建弹窗「角色卡 PNG/JSON」按钮直接
 * 调用），不外露 activity 的 launcher 类型（1.13 版泛型签名与旧版不同，函数最稳）。
 * 查显示名 → 读字节 → [CharacterCardJsonParser.parse]，成功以 [onParsed] 回传
 * 解析产物（Screen 建助手并跳详情）；任一步失败（读不出 / PNG 无卡数据 / JSON
 * 结构非法）走 [onFailed]——由 Screen 接底部提示条告知，失败不再静默。
 * 自 AssistantScreen 拆出（Screen 文件超 200 行软上限）。
 */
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
