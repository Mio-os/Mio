package com.mine.minechat.feature.creation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.generation.VideoGenerationService
import com.mine.minechat.core.domain.repository.VideoProfileRepository
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class VideoCreationModel(val service: VideoGenerationService, profiles: VideoProfileRepository, private val saved: SavedStateHandle) : ViewModel() {
    val sources = profiles.profiles
    val prompt = saved.getStateFlow("video.prompt", "")
    val source = saved.getStateFlow("video.profile", "")
    fun edit(text: String) { saved["video.prompt"] = text }
    fun select(id: String) { saved["video.profile"] = id }
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow("")
    fun submit() {
        if (!busy.compareAndSet(false, true)) return
        val id = source.value
        val text = prompt.value
        val operation = UUID.randomUUID().toString()
        error.value = ""
        viewModelScope.launch {
            try { service.submit(id, text, "library", operation) }
            catch (cancel: CancellationException) { throw cancel }
            catch (e: IllegalArgumentException) { error.value = e.message.orEmpty() }
            catch (_: Exception) { error.value = "无法保存视频任务" }
            finally { busy.value = false }
        }
    }
}
