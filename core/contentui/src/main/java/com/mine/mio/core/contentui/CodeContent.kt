package com.mine.mio.core.contentui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

private const val MaxJsonFormatChars = 200_000
private val PrettyJson = Json { prettyPrint = true }

/** One complete document; previews must not replace the full copy/viewer source. */
data class PreparedCode(val source: String, val text: String, val language: String)

fun prepareJson(source: String): PreparedCode {
    // Only objects and arrays need pretty-printing. Scalars and ordinary tool text stay byte-for-byte intact.
    val first = source.firstOrNull { !it.isWhitespace() }
    val text = if (source.length > MaxJsonFormatChars || first != '{' && first != '[') source else try {
        PrettyJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(source))
    } catch (_: SerializationException) {
        source // Tool results are allowed to be ordinary text rather than valid JSON.
    }
    return PreparedCode(source, text, "json")
}

@Composable
fun CodeContent(
    state: ContentState<PreparedCode>,
    modifier: Modifier = Modifier,
    unavailable: @Composable (ContentState<PreparedCode>) -> Unit,
    renderer: @Composable (PreparedCode) -> Unit,
) {
    // A failed tool preparation explicitly exposes the current raw source through unavailable.
    RichContent(if (state.failure == null) state else state.copy(committed = null), modifier,
        unavailable = unavailable, content = renderer)
}
