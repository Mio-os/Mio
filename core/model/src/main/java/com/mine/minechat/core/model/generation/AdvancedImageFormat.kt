package com.mine.minechat.core.model.generation

private val gemini = listOf("1:1", "2:3", "3:2", "3:4", "4:3", "4:5", "5:4", "9:16", "16:9", "21:9").associateWith { it }
private val openAi = mapOf("1:1" to "1024x1024", "3:2" to "1536x1024", "2:3" to "1024x1536")
private val seedream = mapOf("1:1" to "2048x2048", "4:3" to "2304x1728", "3:4" to "1728x2304",
    "16:9" to "2848x1600", "9:16" to "1600x2848", "3:2" to "2496x1664", "2:3" to "1664x2496", "21:9" to "3136x1344")
private val qwen = mapOf("1:1" to "2048*2048", "4:3" to "2368*1728", "3:4" to "1728*2368",
    "16:9" to "2688*1536", "9:16" to "1536*2688")

val AdvancedImageProtocol.formats: Map<String, String> get() = when (this) {
    AdvancedImageProtocol.COMFYUI -> mapOf("1:1" to "1:1")
    AdvancedImageProtocol.GEMINI -> gemini
    AdvancedImageProtocol.OPENAI_IMAGES -> openAi
    AdvancedImageProtocol.ARK_SEEDREAM -> seedream
    AdvancedImageProtocol.DASHSCOPE_QWEN_IMAGE -> qwen
}
