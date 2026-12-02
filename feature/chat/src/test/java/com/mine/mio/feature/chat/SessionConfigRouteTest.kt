package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.feature.chat.navigation.SessionConfigRoute
import com.mine.mio.feature.chat.navigation.SessionConfigTarget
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
