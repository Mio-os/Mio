package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.feature.chat.navigation.SessionConfigRoute
import com.mine.minechat.feature.chat.navigation.SessionConfigTarget
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SessionConfigRouteTest {
    @Test
    fun `配置路由往返序列化保留子会话身份`() {
        val route = SessionConfigRoute(SessionConfigTarget.Inject, SessionConfigOwner("child", "assistant"))

        assertEquals(route, Json.decodeFromString<SessionConfigRoute>(Json.encodeToString(route)))
    }
}
