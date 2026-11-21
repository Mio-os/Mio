package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Hanime1 工具设置页 VM：管理 Cookie 配置，编辑即时回显 + 防抖落盘，改完下次调用即生效。
class HanimeSettingsViewModel(
    private val settingsRepo: ToolSettingsRepository,
) : ViewModel() {

    private val _cookie = MutableStateFlow("")
    val cookie: StateFlow<String> = _cookie.asStateFlow()

    private var saveJob: Job? = null

    init {
        viewModelScope.launch { _cookie.value = settingsRepo.hanimeCookie.first() }
    }

    fun onCookieChange(text: String) {
        _cookie.value = text
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(500)
            settingsRepo.setHanimeCookie(text)
        }
    }
}
