package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.VercelGateway
import com.mine.mio.core.domain.tool.VercelGatewayResult
import com.mine.mio.core.domain.tool.VercelGatewayResult.Failure
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class VercelSettingsViewModel(
    private val settings: ToolSettingsRepository,
    private val gateway: VercelGateway,
) : ViewModel() {
    private val mutableState = MutableStateFlow(VercelSettingsUiState())
    internal val state = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            mutableState.value = try {
                val key = kotlinx.coroutines.withTimeoutOrNull(5_000L) { settings.vercelGatewayApiKey.first() }
                if (key == null) {
                    VercelSettingsUiState(loading = false, status = R.string.tools_vercel_read_failed)
                } else {
                    VercelSettingsUiState(draft = key, savedKey = key, loading = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "读取 Vercel Gateway Key 失败", e)
                VercelSettingsUiState(loading = false, status = R.string.tools_vercel_read_failed)
            }
        }
    }

    fun onEdit(value: String) {
        mutableState.update { if (it.editable) it.copy(draft = value, status = null) else it }
    }

    fun onSave() {
        val draft = mutableState.value
        if (!draft.canSave) return
        val key = draft.draft.trim()
        mutableState.value = draft.copy(busy = true)
        viewModelScope.launch {
            mutableState.value = try {
                settings.setVercelGatewayApiKey(key)
                draft.copy(
                    draft = key,
                    savedKey = key,
                    status = if (key.isEmpty()) R.string.tools_vercel_cleared else R.string.tools_vercel_saved,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "保存 Vercel Gateway Key 失败", e)
                draft.copy(status = R.string.tools_vercel_save_failed)
            }
        }
    }

    fun onTest() {
        val saved = mutableState.value
        if (!saved.canTest) return
        mutableState.value = saved.copy(busy = true, status = R.string.tools_vercel_testing)
        viewModelScope.launch {
            val status = try {
                when (val result = gateway.search("Vercel AI Gateway 文档")) {
                    is VercelGatewayResult.Success -> R.string.tools_vercel_test_success
                    is Failure -> result.statusMessage()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "测试 Vercel Gateway 连接失败", e)
                R.string.tools_vercel_read_failed
            }
            mutableState.value = saved.copy(status = status)
        }
    }

    private companion object {
        const val TAG = "VercelSettingsViewModel"
    }
}

private fun Failure.statusMessage(): Int = when (this) {
    Failure.NOT_CONFIGURED -> R.string.tools_vercel_key_missing
    Failure.AUTHENTICATION -> R.string.tools_vercel_auth_failed
    Failure.ACCESS -> R.string.tools_vercel_access_denied
    Failure.BUDGET -> R.string.tools_vercel_budget_exhausted
    Failure.RATE_LIMIT -> R.string.tools_vercel_rate_limited
    Failure.NETWORK -> R.string.tools_vercel_network_failed
    Failure.UPSTREAM -> R.string.tools_vercel_upstream_failed
    Failure.INVALID_RESPONSE -> R.string.tools_vercel_invalid_response
    Failure.UNCONFIRMED_EXECUTION -> R.string.tools_vercel_execution_unconfirmed
}
