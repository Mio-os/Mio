package com.mine.minechat.feature.netcapture

import com.fasterxml.jackson.core.JsonProcessingException
import com.mine.minechat.feature.netcapture.component.RequestBodyDocument
import com.mine.minechat.feature.netcapture.component.readJsonDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal const val RequestBodyTab = 2

internal sealed interface RequestBodyState {
    data object Idle : RequestBodyState
    data object Loading : RequestBodyState
    data object Unavailable : RequestBodyState
    class Tree(val document: RequestBodyDocument, val visible: IntArray) : RequestBodyState
    class Raw(val text: String) : RequestBodyState
}

// 每个详情持有一份。点选与滚动落定共用入口；Pager 的邻页预组合不启动读取。
internal class RequestBodySession(
    val id: String,
    private val scope: CoroutineScope,
    private val open: (String) -> InputStream,
) {
    private val current = MutableStateFlow<RequestBodyState>(RequestBodyState.Idle)
    val state = current.asStateFlow()
    private var toggled = emptySet<Int>()
    private var projection: Job? = null

    fun select(tab: Int, bytes: Long?) {
        if (tab != RequestBodyTab || bytes == null || bytes == 0L || current.value != RequestBodyState.Idle) return
        current.value = RequestBodyState.Loading
        scope.launch {
            current.value = withContext(Dispatchers.IO) {
                try {
                    val document = open(id).use(::readJsonDocument)
                    RequestBodyState.Tree(document, document.visibleRows(emptySet()))
                } catch (_: JsonProcessingException) {
                    readRaw()
                } catch (_: IllegalArgumentException) {
                    readRaw()
                } catch (_: IOException) {
                    RequestBodyState.Unavailable
                }
            }
        }
    }

    private fun readRaw(): RequestBodyState = try {
        RequestBodyState.Raw(open(id).bufferedReader().use { it.readText() })
    } catch (_: IOException) {
        RequestBodyState.Unavailable
    }

    fun toggle(index: Int) {
        val tree = current.value as? RequestBodyState.Tree ?: return
        toggled = if (index in toggled) toggled - index else toggled + index
        val expandedChanges = toggled
        projection?.cancel()
        projection = scope.launch {
            val visible = withContext(Dispatchers.Default) { tree.document.visibleRows(expandedChanges) }
            current.value = RequestBodyState.Tree(tree.document, visible)
        }
    }

    fun exportTo(output: OutputStream) {
        open(id).use { it.copyTo(output) }
    }
}
