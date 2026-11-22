package com.mine.minechat.assist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

class AssistantProbeSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        finish()
    }
}
