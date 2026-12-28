package com.mine.mio.feature.assistant

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.mine.mio.core.domain.prompt.card.CharacterCardJsonParser
import com.mine.mio.core.domain.prompt.card.ParsedCharacterCard
import com.mine.mio.core.model.log.MineLog
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val MAX_CARD_IMPORT_BYTES = 16 * 1024 * 1024
private const val CARD_IMPORT_TAG = "CardImportLauncher"

internal fun readBoundedBytes(input: InputStream, maxBytes: Int = MAX_CARD_IMPORT_BYTES): ByteArray {
    val buffer = ByteArray(8 * 1024)
    val output = ByteArrayOutputStream()
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        total += read
        if (total > maxBytes) {
            throw IllegalArgumentException("角色卡文件超过 ${maxBytes / (1024 * 1024)} MiB 上限")
        }
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}

// 角色卡导入文件选择器：IO 线程读盘 + 16 MiB 上限 + 解析，成功回主线程走 onParsed、失败记日志并走 onFailed。
@Composable
internal fun rememberCardImportLauncher(
    onParsed: (ParsedCharacterCard) -> Unit,
    onFailed: () -> Unit,
): (String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val parsed = try {
                    withContext(Dispatchers.IO) {
                        val resolver = context.contentResolver
                        // 文件显示名（解析器判格式用）；取不到则逐级回落
                        val fileName = resolver.query(uri, null, null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                if (column >= 0) cursor.getString(column) else null
                            } else null
                        } ?: uri.lastPathSegment ?: "card.json"
                        val bytes = resolver.openInputStream(uri)?.use { readBoundedBytes(it) }
                            ?: error("无法读取文件")
                        CharacterCardJsonParser.parse(fileName, bytes)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(CARD_IMPORT_TAG, "import character card failed: uri=$uri", e)
                    null
                }
                if (parsed != null) onParsed(parsed) else onFailed()
            }
        }
    }
    return { mime -> launcher.launch(mime) }
}
