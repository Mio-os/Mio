package com.mine.mio

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.mine.mio.core.domain.tool.McpOAuthCoordinator

// MCP OAuth 2.1 外部浏览器回调透明中转页：
// 外部浏览器发起的 ACTION_VIEW 不带 SINGLE_TOP/CLEAR_TOP，直接落 MainActivity（standard）会新建第二份实例并回主页；
// 本页以空 taskAffinity 接住回调，再用 NEW_TASK | CLEAR_TOP | SINGLE_TOP 唤回原任务栈的 MainActivity（保住 MCP 详情页）后立即退出。
class McpOAuthCallbackActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val callbackUri = extractValidCallbackUri(intent)
        if (callbackUri != null) {
            startActivity(buildForwardIntent(this, callbackUri))
        }
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        internal const val FORWARD_FLAGS: Int =
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP

        internal fun isOAuthCallbackUri(scheme: String?, host: String?): Boolean =
            scheme == McpOAuthCoordinator.CALLBACK_SCHEME && host == McpOAuthCoordinator.CALLBACK_HOST

        private fun extractValidCallbackUri(intent: Intent?): Uri? {
            if (intent?.action != Intent.ACTION_VIEW) return null
            val data = intent.data ?: return null
            return data.takeIf { isOAuthCallbackUri(it.scheme, it.host) }
        }

        internal fun buildForwardIntent(context: Context, callbackUri: Uri): Intent =
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = callbackUri
                flags = FORWARD_FLAGS
            }
    }
}
