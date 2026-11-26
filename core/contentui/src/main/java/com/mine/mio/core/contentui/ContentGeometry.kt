package com.mine.mio.core.contentui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable

/** Small restore metadata only; no text, prepared document or permanent minimum height is saved. */
internal data class ContentGeometry(val documentKey: String, val configurationKey: String, val height: Int)

private val GeometrySaver = listSaver<ContentGeometry, Any>(
    save = { listOf(it.documentKey, it.configurationKey, it.height) },
    restore = { ContentGeometry(it[0] as String, it[1] as String, it[2] as Int) },
)

@Composable
internal fun rememberContentGeometry(): MutableState<ContentGeometry> =
    rememberSaveable(stateSaver = GeometrySaver) { mutableStateOf(ContentGeometry("", "", 0)) }
