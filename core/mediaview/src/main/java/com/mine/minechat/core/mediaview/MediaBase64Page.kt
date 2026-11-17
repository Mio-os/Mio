package com.mine.minechat.core.mediaview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import com.mine.minechat.core.domain.repository.MediaBase64PageBytes
import com.mine.minechat.core.domain.repository.MediaRepository
import kotlinx.coroutines.CancellationException

private data class Base64Page(val text: String, val hasNext: Boolean)

@Composable
internal fun MediaBase64Page(repository: MediaRepository, reference: String, onDismiss: () -> Unit) {
    var page by remember(reference) { mutableIntStateOf(0) }
    val result by produceState<Result<Base64Page>?>(null, reference, page) {
        value = null
        try {
            val text = repository.base64Page(reference, page)
            val size = repository.imageInfo(reference).sizeBytes ?: 0
            value = Result.success(Base64Page(text, size > (page.toLong() + 1) * MediaBase64PageBytes))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            value = Result.failure(failure)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.media_base64_page, page + 1)) },
        text = { Base64Text(result) },
        confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = page > 0, onClick = { page-- }) { Text(stringResource(R.string.media_previous)) }
                TextButton(enabled = result?.getOrNull()?.hasNext == true, onClick = { page++ }) {
                    Text(stringResource(R.string.media_next))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.media_close)) }
            }
        },
    )
}

@Composable
private fun Base64Text(result: Result<Base64Page>?) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        when {
            result == null -> CircularProgressIndicator()
            result.isFailure -> Text(stringResource(R.string.media_operation_failed))
            else -> SelectionContainer {
                Text(result.getOrThrow().text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
