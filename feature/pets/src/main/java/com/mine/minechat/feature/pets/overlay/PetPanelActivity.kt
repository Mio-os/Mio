package com.mine.minechat.feature.pets.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.ResultReceiver
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.feature.pets.PetInteraction
import com.mine.minechat.feature.pets.PetVoiceDraft
import com.mine.minechat.feature.pets.component.PetInputCard
import com.mine.minechat.feature.pets.component.PetTheme
import com.mine.minechat.feature.pets.component.PetVoiceCard
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import kotlin.math.roundToInt

class PetPanelActivity : ComponentActivity() {
    private val interaction: PetInteraction by inject()
    private val overlay: PetOverlayController by inject()
    private val settings: SettingsRepository by inject()
    private var voiceMode by mutableStateOf(false)
    private var voiceError by mutableStateOf<String?>(null)
    private var transcript by mutableStateOf<PetVoiceDraft?>(null)
    private var autoRecord by mutableStateOf(false)
    private var microphoneRequested by mutableStateOf(false)
    private var recordingRequested by mutableStateOf(false)
    private var contentHeight = 0
    private var imeBottom = 0
    private var heightLimit by mutableIntStateOf(1)
    private val askMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        microphoneRequested = false
        if (!voiceMode || isFinishing || !overlay.state.value.active) return@registerForActivityResult
        if (granted) {
            if (hasWindowFocus()) startRecording() else autoRecord = true
        } else voiceError = "未获取麦克风权限"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!overlay.state.value.active) {
            finish()
            return
        }
        voiceMode = savedInstanceState?.getBoolean(PetVoiceMode) ?: intent.getBooleanExtra(PetVoiceMode, false)
        autoRecord = voiceMode && savedInstanceState == null
        transcript = savedInstanceState?.getString(PetVoiceText)?.let { text ->
            savedInstanceState.getString(PetVoiceAssistant)?.let { assistant ->
                PetVoiceDraft(PetBinding(assistant, savedInstanceState.getString(PetVoiceSession)), text)
            }
        }
        configureWindow()
        lifecycleScope.launch { overlay.anchor.filterNotNull().collect { position() } }
        setContent {
            val state by interaction.state.collectAsStateWithLifecycle()
            val running by overlay.state.collectAsStateWithLifecycle()
            LaunchedEffect(running.active) { if (!running.active) finish() }
            LaunchedEffect(state.voice.error) { if (state.voice.error != null) recordingRequested = false }
            PetTheme(settings) {
                val limit = with(LocalDensity.current) { heightLimit.toDp() }
                Box(Modifier.heightIn(max = limit).onSizeChanged {
                    if (contentHeight != it.height) {
                        contentHeight = it.height
                        window.decorView.post { position() }
                    }
                }) {
                    if (voiceMode) {
                        val draft = transcript
                        PetVoiceCard(
                            state.voice, voiceError ?: state.controls.error,
                            autoRecord || microphoneRequested || recordingRequested, draft?.text, state.busy,
                            ::requestVoice, interaction::finishRecording,
                            send = { draft?.let { interaction.sendVoice(it, ::finish) } },
                            close = ::cancelVoice,
                        )
                    } else {
                        PetInputCard(state, ::finish, interaction::onDraft, interaction::onSend, ::enterVoice)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (overlay.state.value.active) overlay.activityVisible.value = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && autoRecord) {
            autoRecord = false
            requestVoice()
        }
    }

    override fun onStop() {
        overlay.activityVisible.value = false
        if (recordingRequested) {
            interaction.cancelRecording()
            recordingRequested = false
            voiceError = "录音已中断"
        }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(PetVoiceMode, voiceMode)
        transcript?.let {
            outState.putString(PetVoiceText, it.text)
            outState.putString(PetVoiceAssistant, it.binding.assistantId)
            outState.putString(PetVoiceSession, it.binding.sessionId)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            IntentCompat.getParcelableExtra(intent, PetPanelReceiver, ResultReceiver::class.java)?.send(0, null)
        }
    }

    private fun enterVoice() {
        voiceMode = true
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
        requestVoice()
    }

    private fun requestVoice() {
        if (microphoneRequested) return
        voiceError = null
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startRecording()
        } else {
            microphoneRequested = true
            askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startRecording() {
        recordingRequested = interaction.startRecording { draft ->
            transcript = draft
            recordingRequested = false
        }
        if (recordingRequested) transcript = null else voiceError = "暂时无法录音，请重试"
    }

    private fun cancelVoice() {
        autoRecord = false
        interaction.cancelRecording()
        recordingRequested = false
        finish()
    }

    @SuppressLint("RtlHardcoded")
    private fun configureWindow() {
        if (voiceMode) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        window.attributes = window.attributes.apply {
            gravity = Gravity.TOP or Gravity.LEFT
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
        position()
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { _, insets ->
            val local = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            if (local != imeBottom) {
                imeBottom = local
                window.decorView.post { position() }
            }
            insets
        }
    }

    private fun position() {
        val at = overlay.anchor.value ?: return
        val area = at.available(if (voiceMode) 0 else imeBottom)
        val margin = px(CardMarginDp).coerceAtMost((minOf(area.width, area.height) - 1).coerceAtLeast(0) / 2)
        val available = area.copy(left = area.left + margin, top = area.top + margin,
            right = area.right - margin, bottom = area.bottom - margin)
        heightLimit = available.height
        val width = px(CardWidthDp).coerceAtMost(available.width)
        val height = contentHeight.takeIf { it > 0 } ?: px(InitialHeightDp)
        val target = petPanelPosition(at.pet, available, IntSize(width, height), px(CardGapDp))
        val params = window.attributes
        if (params.x == target.left && params.y == target.top && params.width == width) return
        window.attributes = params.apply {
            this.width = width
            this.height = WindowManager.LayoutParams.WRAP_CONTENT
            x = target.left
            y = target.top
        }
    }

    private fun px(dp: Int) = (resources.displayMetrics.density * dp).roundToInt()
}

internal fun petPanelIntent(context: Context, voice: Boolean = false): Intent =
    Intent(context, PetPanelActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .apply { if (voice) addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION) }
        .putExtra(PetVoiceMode, voice)

internal const val PetPanelReceiver = "pet_panel_receiver"
private const val PetVoiceMode = "pet_voice_mode"
private const val PetVoiceText = "pet_voice_text"
private const val PetVoiceAssistant = "pet_voice_assistant"
private const val PetVoiceSession = "pet_voice_session"
private const val InitialHeightDp = 170
