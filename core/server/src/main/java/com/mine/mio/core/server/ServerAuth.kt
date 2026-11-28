package com.mine.mio.core.server

import com.mine.mio.core.server.api.ApiError
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.ServerProtocol
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respond
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class ServerAuth(private val expectedToken: String) {
    private val expectedBytes = expectedToken.toByteArray(Charsets.UTF_8)

    fun isTokenRequired(): Boolean = expectedToken.isNotBlank()

    fun verifyBearerHeader(headerValue: String?): Boolean {
        if (!isTokenRequired()) return true
        val raw = headerValue?.trim() ?: return false
        if (!raw.startsWith("Bearer ", ignoreCase = true)) return false
        val provided = raw.substring(7).trim()
        return constantTimeEquals(provided)
    }

    fun constantTimeEquals(provided: String): Boolean {
        if (!isTokenRequired()) return true
        if (provided.isEmpty()) return false
        return MessageDigest.isEqual(expectedBytes, provided.toByteArray(Charsets.UTF_8))
    }

    fun signMediaToken(ref: String, expiresAtEpochSec: Long): String {
        if (!isTokenRequired()) return "open"
        val payload = "$ref|$expiresAtEpochSec"
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(expectedBytes, "HmacSHA256"))
        }
        val sig = Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(payload.toByteArray(Charsets.UTF_8)))
        return "$expiresAtEpochSec.$sig"
    }

    fun verifyMediaToken(ref: String, token: String?, nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean {
        if (!isTokenRequired()) return true
        if (token.isNullOrBlank()) return false
        val dot = token.indexOf('.')
        if (dot <= 0) return false
        val exp = token.substring(0, dot).toLongOrNull() ?: return false
        if (exp < nowEpochSec) return false
        val expected = signMediaToken(ref, exp)
        return MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), token.toByteArray(Charsets.UTF_8))
    }
}

internal fun bearerAuthPlugin(auth: ServerAuth) =
    createRouteScopedPlugin(name = "MioBearerAuth") {
        onCall { call ->
            call.response.header(ServerProtocol.HEADER_PROTOCOL, ServerProtocol.VERSION.toString())
            val reqPath = call.request.path()
            if (reqPath == "${ServerProtocol.API_PREFIX}/health") return@onCall
            val allowSignedMedia = reqPath == "${ServerProtocol.API_PREFIX}/media/content"
            val authorized = auth.verifyBearerHeader(call.request.headers[HttpHeaders.Authorization]) ||
                (allowSignedMedia && auth.verifyMediaToken(
                    ref = call.request.queryParameters["ref"].orEmpty(),
                    token = call.request.queryParameters["sig"],
                ))
            if (!authorized) {
                call.respond(
                    HttpStatusCode.Unauthorized,
                    ApiError(code = ApiErrorCodes.UNAUTHORIZED, message = "Missing or invalid Bearer token"),
                )
            }
        }
    }
