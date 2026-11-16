package com.mine.minechat.feature.chat.message.parts

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mine.minechat.feature.chat.R
import java.io.OutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ImageBase64Export(name: String, export: suspend (OutputStream) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    try {
                        val target = context.contentResolver.openOutputStream(uri, "wt")
                            ?: throw IOException("Unable to open destination")
                        target.use { export(it) }
                    } catch (failure: Exception) {
                        runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }
                        throw failure
                    }
                }
                Toast.makeText(context, R.string.image_base64_exported, Toast.LENGTH_SHORT).show()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(context, R.string.image_base64_export_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    TextButton(
        onClick = { launcher.launch("$name.b64") },
        colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
    ) {
        Text(stringResource(R.string.image_base64_export))
    }
}
