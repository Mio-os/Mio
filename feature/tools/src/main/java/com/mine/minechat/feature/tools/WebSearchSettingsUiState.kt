package com.mine.minechat.feature.tools

import com.mine.minechat.core.model.WebSearchService

data class WebSearchSettingsUiState(
    val draft: WebSearchService? = null,
    val creating: Boolean = false,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val finished: Boolean = false,
    val status: String? = null,
)
