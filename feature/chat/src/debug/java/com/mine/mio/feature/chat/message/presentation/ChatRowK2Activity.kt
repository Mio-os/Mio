package com.mine.mio.feature.chat.message.presentation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import com.mine.mio.core.designsystem.theme.MioTheme

// 仅 debug 的离线手动验收宿主，无正式路由、菜单、网络或真实会话读写。
class ChatRowK2Activity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MioTheme { ChatRowK2Screen(remember { ChatRowK2State() }) } }
    }
}
