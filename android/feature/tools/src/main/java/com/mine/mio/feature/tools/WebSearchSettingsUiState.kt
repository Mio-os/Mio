package com.mine.mio.feature.tools

import com.mine.mio.core.model.WebSearchService

data class WebSearchSettingsUiState(
    val draft: WebSearchService? = null,
    val creating: Boolean = false,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val finished: Boolean = false,
    val status: String? = null,
)
