package com.mine.minechat.feature.chat.message.parts

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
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
    val snackbar = rememberAppSnackbarState()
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
                snackbar.show(context.getString(R.string.image_base64_exported), AppSnackbarType.Success)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                snackbar.show(context.getString(R.string.image_base64_export_failed), AppSnackbarType.Error)
            }
        }
    }
    TextButton(onClick = { launcher.launch("$name.b64") }) {
        Text(stringResource(R.string.image_base64_export))
    }
}
