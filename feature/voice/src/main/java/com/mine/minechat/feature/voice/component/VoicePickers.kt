package com.mine.minechat.feature.voice.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.feature.voice.R

/**
 * 本页所有「选一个值」的弹层，统一复用公共件 [SingleOptionPickerDialog]。
 *
 * 不另造弹层形状——与全局配置页的预设/世界书选择、聊天注入页的四类选择同款，
 * 保证「选一个值」在全 App 是同一个交互。
 */

/**
 * 常见音频容器格式（顺序 = 推荐度）。
 *
 * 列出来供点选，**但存储层不做白名单校验**：OpenAI 支持六种、硅基流动只四种，
 * 取交集会阉割能力；用户填冷门值也应能用。这里只是「列表里挑比手打不容易错」。
 */
internal val VoiceFormats = listOf("mp3", "wav", "opus", "aac", "flac", "pcm")

/** 提供商选择（TTS / ASR 共用同一形状，标题由调用方给）。 */
@Composable
internal fun VoiceProviderPicker(
    title: String,
    providers: List<Pair<String, String>>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    SingleOptionPickerDialog(
        title = title,
        // 最前面塞一条空 id 的「不使用」，供解绑（世界书/正则/知识库同款做法）
        options = listOf(OptionPickerItem(id = "", label = stringResource(R.string.voice_unset))) +
            providers.map { (id, name) -> OptionPickerItem(id = id, label = name) },
        selectedId = selectedId,
        onSelect = onSelect,
        onDismiss = onDismiss,
    )
}

/** 音频格式选择。 */
@Composable
internal fun VoiceFormatPicker(
    current: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    SingleOptionPickerDialog(
        title = stringResource(R.string.voice_tts_format),
        options = VoiceFormats.map { OptionPickerItem(id = it, label = it.uppercase()) },
        selectedId = current,
        onSelect = onSelect,
        onDismiss = onDismiss,
    )
}
