package com.mine.mio.core.mediaview

import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class MediaExport(val name: String, val write: suspend (OutputStream) -> Unit)

@Composable
internal fun MediaFileButton(
    label: Int,
    mime: String,
    prepare: suspend () -> MediaExport,
    onSaved: () -> Unit,
    onFailure: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    val context = LocalContext.current
    val snackbar = rememberAppSnackbarState()
    val exportDoneText = stringResource(R.string.media_export_done)
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<MediaExport?>(null) }
    var busy by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        val export = pending
        pending = null
        if (uri == null || export == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val resolver = context.contentResolver
                    try {
                        requireNotNull(resolver.openOutputStream(uri, "wt")).use { export.write(it) }
                    } catch (failure: Exception) {
                        runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                        throw failure
                    }
                }
                snackbar.show(exportDoneText, AppSnackbarType.Success)
                onSaved()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                onFailure()
            } finally {
                busy = false
            }
        }
    }
    MediaPreviewAction(label = label, modifier = modifier, enabled = enabled && !busy && pending == null, onClick = {
        busy = true
        scope.launch {
            try {
                val export = prepare()
                pending = export
                launcher.launch(export.name)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                pending = null
                onFailure()
            } finally {
                busy = false
            }
        }
    })
}
