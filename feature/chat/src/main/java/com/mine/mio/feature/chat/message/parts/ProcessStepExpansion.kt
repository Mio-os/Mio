package com.mine.mio.feature.chat.message.parts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable

/** Each logical thought/tool owns its inner expansion independently of its process group. */
internal val LocalProcessStepExpansion = compositionLocalOf<MutableState<Boolean>?> { null }

@Composable
internal fun rememberProcessStepExpansion(): MutableState<Boolean> =
    LocalProcessStepExpansion.current ?: rememberSaveable { mutableStateOf(false) }
