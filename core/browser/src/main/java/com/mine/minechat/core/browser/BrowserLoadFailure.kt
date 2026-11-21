package com.mine.minechat.core.browser

import android.net.http.SslError
import android.webkit.WebViewClient

/** Details supplied by WebView for a failed main-frame request. */
data class BrowserLoadFailure(
    val kind: String,
    val code: Int,
    val description: String,
    val url: String,
) {
    internal fun toResult() = BrowserResult("load_failed", url = url, loadFailure = this)

    // Resource URLs exclude the fragment even when the top-level address contains it.
    internal fun matches(address: String) = url.substringBefore('#') == address.substringBefore('#')

    internal companion object {
        fun http(url: String, status: Int, reason: String?): BrowserLoadFailure {
            val description = reason?.takeIf { it.isNotBlank() } ?: when (status) {
                400 -> "Bad Request"
                401 -> "Unauthorized"
                403 -> "Forbidden"
                404 -> "Not Found"
                408 -> "Request Timeout"
                429 -> "Too Many Requests"
                500 -> "Internal Server Error"
                502 -> "Bad Gateway"
                503 -> "Service Unavailable"
                504 -> "Gateway Timeout"
                else -> "HTTP $status"
            }
            return BrowserLoadFailure("http", status, description, url)
        }

        fun network(url: String, code: Int, description: CharSequence?): BrowserLoadFailure {
            val reason = description?.toString()?.takeIf { it.isNotBlank() } ?: when (code) {
                WebViewClient.ERROR_HOST_LOOKUP -> "Host name lookup failed"
                WebViewClient.ERROR_CONNECT -> "Connection failed"
                WebViewClient.ERROR_IO -> "Network I/O error"
                WebViewClient.ERROR_TIMEOUT -> "Connection timed out"
                WebViewClient.ERROR_REDIRECT_LOOP -> "Too many redirects"
                WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "TLS handshake failed"
                else -> "WebView network error $code"
            }
            return BrowserLoadFailure("network", code, reason, url)
        }

        fun tls(url: String, code: Int): BrowserLoadFailure {
            val reason = when (code) {
                SslError.SSL_NOTYETVALID -> "Certificate is not yet valid"
                SslError.SSL_EXPIRED -> "Certificate has expired"
                SslError.SSL_IDMISMATCH -> "Certificate hostname mismatch"
                SslError.SSL_UNTRUSTED -> "Certificate authority is not trusted"
                SslError.SSL_DATE_INVALID -> "Certificate date is invalid"
                else -> "Invalid TLS certificate"
            }
            return BrowserLoadFailure("tls", code, reason, url)
        }
    }
}
