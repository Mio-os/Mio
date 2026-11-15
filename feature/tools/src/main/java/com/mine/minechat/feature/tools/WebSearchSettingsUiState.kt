package com.mine.minechat.feature.tools

import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchEngine
import com.mine.minechat.core.model.WebSearchSettings

data class WebSearchSettingsUiState(
    val saved: WebSearchSettings? = null,
    val draft: WebSearchConnection = WebSearchConnection(WebSearchEngine.ZHIPU),
    val busy: Boolean = false,
    val status: String? = null,
)
