package com.mine.minechat.core.domain.generation

import kotlinx.serialization.json.JsonObject

fun interface ComfyDefinitions {
    suspend fun read(base: String,key: String): JsonObject
}

fun interface ComfyProfileTest {
    suspend fun verify(base: String,key: String,graph: com.mine.minechat.core.comfy.ComfyWorkflow,args: JsonObject,video: Boolean): String
}
