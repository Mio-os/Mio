package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Hanime1 工具设置页 VM：管理 Cookie 配置，编辑即时回显 + 防抖落盘，改完下次调用即生效。
class HanimeSettingsViewModel(
    private val settingsRepo: ToolSettingsRepository,
    private val flushDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val boundNodeId: String? = serverNodes?.activeState?.value?.activeNodeId
    private fun isBoundNodeActive(): Boolean =
        boundNodeId == null || serverNodes?.activeState?.value?.activeNodeId == boundNodeId

    private val _cookie = MutableStateFlow("")
    val cookie: StateFlow<String> = _cookie.asStateFlow()

    private var saveJob: Job? = null
    private var userEdited = false
    private var pendingCookie: String? = null

    init {
        viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            try {
                val loaded = settingsRepo.hanimeCookie.first()
                if (!userEdited && isBoundNodeActive()) _cookie.value = loaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "读取 Hanime Cookie 失败", e)
            }
        }
    }

    fun onCookieChange(text: String) {
        userEdited = true
        pendingCookie = text
        _cookie.value = text
        saveJob?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            delay(500)
            if (isBoundNodeActive()) {
                try {
                    settingsRepo.setHanimeCookie(text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "保存 Hanime Cookie 失败", e)
                }
            }
            if (saveJob === coroutineContext[Job] && pendingCookie == text) {
                pendingCookie = null
            }
        }
        saveJob = job
        job.start()
    }

    override fun onCleared() {
        val toFlush = pendingCookie
        pendingCookie = null
        saveJob?.cancel()
        saveJob = null
        if (toFlush != null && isBoundNodeActive()) {
            CoroutineScope(SupervisorJob() + flushDispatcher).launch {
                if (!isBoundNodeActive()) return@launch
                try {
                    settingsRepo.setHanimeCookie(toFlush)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "onCleared 冲刷 Hanime Cookie 失败", e)
                }
            }
        }
        super.onCleared()
    }

    private companion object {
        const val TAG = "HanimeSettingsViewModel"
    }
}
