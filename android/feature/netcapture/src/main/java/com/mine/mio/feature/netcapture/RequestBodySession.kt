package com.mine.mio.feature.netcapture

import com.fasterxml.jackson.core.JsonProcessingException
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.netcapture.component.RequestBodyDocument
import com.mine.mio.feature.netcapture.component.TextLineIndex
import com.mine.mio.feature.netcapture.component.readJsonDocument
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val RequestBodyTab = 2
internal const val MAX_RAW_PREVIEW_BYTES = 2 * 1024 * 1024
internal const val RAW_PREVIEW_TRUNCATED_NOTICE =
    "\n\n... [预览已截断：原始请求体超过 2 MiB，请使用右上角导出查看完整内容]"

internal sealed interface RequestBodyState {
    data object Idle : RequestBodyState
    data object Loading : RequestBodyState
    data object Unavailable : RequestBodyState
    class Tree(
        val document: RequestBodyDocument,
        val visible: IntArray,
        val collapsed: Set<Int> = emptySet(),
    ) : RequestBodyState

    class Raw(val text: String, val lines: TextLineIndex) : RequestBodyState
}

// 每个详情持有一份。点选与滚动落定共用入口；Pager 的邻页预组合不启动读取。
internal class RequestBodySession(
    val id: String,
    private val scope: CoroutineScope,
    private val maxRawPreviewBytes: Int,
    private val open: (String) -> InputStream,
) {
    constructor(
        id: String,
        scope: CoroutineScope,
        open: (String) -> InputStream,
    ) : this(id, scope, MAX_RAW_PREVIEW_BYTES, open)
    private val current = MutableStateFlow<RequestBodyState>(RequestBodyState.Idle)
    val state = current.asStateFlow()
    private var collapsed = emptySet<Int>()
    private var projection: Job? = null

    fun select(tab: Int, bytes: Long?) {
        if (tab != RequestBodyTab || bytes == null || bytes == 0L || current.value != RequestBodyState.Idle) return
        current.value = RequestBodyState.Loading
        scope.launch {
            current.value = withContext(Dispatchers.IO) {
                try {
                    val document = open(id).use(::readJsonDocument)
                    RequestBodyState.Tree(document, document.visibleRows(emptySet()), emptySet())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: JsonProcessingException) {
                    readRaw()
                } catch (_: IllegalArgumentException) {
                    readRaw()
                } catch (e: Exception) {
                    MineLog.w(TAG, "load request body failed: id=$id", e)
                    RequestBodyState.Unavailable
                }
            }
        }
    }

    private fun readRaw(): RequestBodyState = try {
        val text = open(id).use { input -> readBoundedRawPreview(input, maxRawPreviewBytes) }
        RequestBodyState.Raw(text, TextLineIndex.build(text))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w(TAG, "read raw request body failed: id=$id", e)
        RequestBodyState.Unavailable
    }

    fun toggle(index: Int) {
        val tree = current.value as? RequestBodyState.Tree ?: return
        collapsed = if (index in collapsed) collapsed - index else collapsed + index
        updateProjection(tree.document, collapsed)
    }

    fun setAllCollapsed(collapseAll: Boolean) {
        val tree = current.value as? RequestBodyState.Tree ?: return
        collapsed = if (collapseAll) tree.document.allContainerIndices() else emptySet()
        updateProjection(tree.document, collapsed)
    }

    private fun updateProjection(document: RequestBodyDocument, nextCollapsed: Set<Int>) {
        projection?.cancel()
        projection = scope.launch {
            val visible = withContext(Dispatchers.Default) { document.visibleRows(nextCollapsed) }
            current.value = RequestBodyState.Tree(document, visible, nextCollapsed)
        }
    }

    fun exportTo(output: OutputStream) {
        open(id).use { it.copyTo(output) }
    }

    private companion object {
        const val TAG = "RequestBodySession"
    }
}

internal fun readBoundedRawPreview(input: InputStream, maxBytes: Int = MAX_RAW_PREVIEW_BYTES): String {
    val limit = maxBytes.coerceAtLeast(0)
    val buffer = ByteArray(8 * 1024)
    val out = ByteArrayOutputStream(minOf(limit, 64 * 1024))
    var remaining = limit
    var truncated = false
    while (true) {
        val toRead = if (remaining > 0) minOf(buffer.size, remaining) else 1
        val read = input.read(buffer, 0, toRead)
        if (read <= 0) break
        if (remaining > 0) {
            out.write(buffer, 0, read)
            remaining -= read
        } else {
            truncated = true
            break
        }
    }
    val text = out.toByteArray().toString(Charsets.UTF_8)
    return if (truncated) text + RAW_PREVIEW_TRUNCATED_NOTICE else text
}
