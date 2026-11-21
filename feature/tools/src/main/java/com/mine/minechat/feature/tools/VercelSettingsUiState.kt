package com.mine.minechat.feature.tools

import androidx.annotation.StringRes

internal data class VercelSettingsUiState(
    val draft: String = "",
    val savedKey: String = "",
    val loading: Boolean = true,
    val busy: Boolean = false,
    @StringRes val status: Int? = null,
) {
    val editable: Boolean get() = !loading && !busy
    val canSave: Boolean get() = editable && draft.trim() != savedKey
    val canTest: Boolean get() = editable && savedKey.isNotEmpty() && !canSave
}
