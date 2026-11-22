package com.mine.minechat.assist

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout

class MineChatVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
        Log.i(AssistTag, "Voice interaction service ready")
    }
}

class MineChatVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = MineChatVoiceSession(this)
}

// Android 助理资格需要声明识别服务，唤起测试本身没有语音识别。
class MineChatRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        listener.error(SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onStopListening(listener: Callback) = Unit

    override fun onCancel(listener: Callback) = Unit
}

private class MineChatVoiceSession(context: Context) : VoiceInteractionSession(context) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        Log.i(AssistTag, "Voice interaction session shown, flags=$showFlags")
    }

    @SuppressLint("SetTextI18n") // 真机验收使用与系统语言无关的固定提示。
    override fun onCreateContentView(): View = FrameLayout(context).apply {
        val status = Button(context).apply {
            text = "MineChat 数字助理已唤起"
            setOnClickListener { hide() }
        }
        addView(status, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
    }
}

private const val AssistTag = "MineChatAssist"
