package com.mine.minechat.core.designsystem.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// 模型图标匹配：一图标一规则（别名表 + 基名 1:1），名字先归一化再完全相等比较。
// 归一化 = 剥最后一个 '/' 前缀 → 截到首个非英文字母/数字 → 小写；不认连接符清单、不做正则/子串。
class ModelIconMatchTest {

    // 与 assets/icons/model/ 现有文件同形（基名，已去 -color / 主题后缀）
    private val assets = setOf(
        "agnesai", "ai360", "claude", "deepseek", "doubao", "gemini", "gemma", "glm",
        "grok", "hunyuan", "kimi", "ling", "llama", "longcat", "mimo", "minimax", "mistral",
        "muse", "nemotron", "openai", "qwen", "stepfun",
    )

    // ── 归一化：剥前缀 + 截断 + 小写 ──

    @Test
    fun `剥前缀后截到首个非字母数字字符再小写`() {
        assertEquals("glm", BrandIconResolver.modelKeyOf("zai-org/GLM-5.3-Flash"))
        assertEquals("gpt", BrandIconResolver.modelKeyOf("GPT-4o"))
        assertEquals("deepseek", BrandIconResolver.modelKeyOf("DeepSeek-chat"))
        assertEquals("gemini", BrandIconResolver.modelKeyOf("gemini-2.5-pro"))
    }

    @Test
    fun `多级网关前缀只留最后一段`() {
        assertEquals("glm", BrandIconResolver.modelKeyOf("xxx/yyyy/zai-org/GLM-5.3-Flash"))
        assertEquals("hunyuan", BrandIconResolver.modelKeyOf("a/b/c/hunyuan-large"))
    }

    @Test
    fun `无连接符的短型号原样保留`() {
        assertEquals("hy3", BrandIconResolver.modelKeyOf("hy3"))
        assertEquals("hy4", BrandIconResolver.modelKeyOf("hy4"))
        assertEquals("muse", BrandIconResolver.modelKeyOf("muse"))
        // 不截断：hybrid 是完整词，不会变成 hy
        assertEquals("hybrid", BrandIconResolver.modelKeyOf("hybrid-7b"))
    }

    @Test
    fun `中文起点截为空串`() {
        assertEquals("", BrandIconResolver.modelKeyOf("混元-3"))
    }

    // ── 别名表：一个图标认多条别名 ──

    @Test
    fun `混元四别名同指一枚图标`() {
        assertEquals("hunyuan", BrandIconResolver.modelIconKeyFor("hy3", assets))
        assertEquals("hunyuan", BrandIconResolver.modelIconKeyFor("hy4", assets))
        assertEquals("hunyuan", BrandIconResolver.modelIconKeyFor("hunyuan", assets))
        assertEquals("hunyuan", BrandIconResolver.modelIconKeyFor("tencent", assets))
    }

    @Test
    fun `GPT 系只认 gpt 一条`() {
        assertEquals("openai", BrandIconResolver.modelIconKeyFor("gpt", assets))
        // o3 不入表 ⇒ 命中不了，交回上层回落首字母
        assertNull(BrandIconResolver.modelIconKeyFor("o3", assets))
    }

    @Test
    fun `AgnesAI 两名同指一枚图标`() {
        assertEquals("agnesai", BrandIconResolver.modelIconKeyFor("agnesai", assets))
        assertEquals("agnesai", BrandIconResolver.modelIconKeyFor("agnes", assets))
    }

    // Qwen 版本号粘品牌词的命名族：qwen3 / qwen3.5 / qwen3.7 / qwen3.8 剥完都是 qwen3；
    // qwen 3.6 空格截断剥完是 qwen（基名本身）；qwen4 独立一条
    @Test
    fun `Qwen 版本型号全族命中`() {
        assertEquals("qwen", BrandIconResolver.modelIconKeyFor("qwen3", assets))
        assertEquals("qwen", BrandIconResolver.modelIconKeyFor("qwen4", assets))
    }

    // ── 基名 1:1（没说的都不带额外别名） ──

    @Test
    fun `图标基名自身天然命中`() {
        assertEquals("glm", BrandIconResolver.modelIconKeyFor("glm", assets))
        assertEquals("muse", BrandIconResolver.modelIconKeyFor("muse", assets))
        assertEquals("nemotron", BrandIconResolver.modelIconKeyFor("nemotron", assets))
        assertEquals("ling", BrandIconResolver.modelIconKeyFor("ling", assets))
        assertEquals("longcat", BrandIconResolver.modelIconKeyFor("longcat", assets))
        assertEquals("llama", BrandIconResolver.modelIconKeyFor("llama", assets))
        assertEquals("qwen", BrandIconResolver.modelIconKeyFor("qwen", assets))
        assertEquals("gemma", BrandIconResolver.modelIconKeyFor("gemma", assets))
    }

    @Test
    fun `未登记的名字不误命`() {
        // hybrid 归一化后是 hybrid，不等于 hy3/hy4，不得被混元带走
        assertNull(BrandIconResolver.modelIconKeyFor("hybrid", assets))
        assertNull(BrandIconResolver.modelIconKeyFor("o3", assets))
        assertNull(BrandIconResolver.modelIconKeyFor("gemini3", assets))
        assertNull(BrandIconResolver.modelIconKeyFor("", assets))
    }

    // ── 端到端：原始模型名 → 图标键 ──

    @Test
    fun `端到端归一化后查表`() {
        fun hit(name: String) = BrandIconResolver.modelIconKeyFor(BrandIconResolver.modelKeyOf(name), assets)
        assertEquals("glm", hit("zai-org/GLM-5.3-Flash"))
        assertEquals("glm", hit("xxx/yyy/zai-org/GLM-5.3"))
        assertEquals("openai", hit("gpt-4o"))
        assertEquals("deepseek", hit("deepseek-chat"))
        assertEquals("hunyuan", hit("hy3"))
        assertEquals("hunyuan", hit("hy4"))
        // hy-3 按规则剥完是 hy（横杠处截断），不等于 hy3/hy4 ⇒ 不命中——规则后果，如实钉死
        assertNull(hit("hy-3"))
        assertEquals("muse", hit("muse-1.5"))
        assertEquals("nemotron", hit("nemotron-3.5"))
        assertEquals("ling", hit("ling-3.1"))
        // Qwen 版本族：点号/空格截断后分别落到 qwen3 / qwen / qwen4
        assertEquals("qwen", hit("qwen3"))
        assertEquals("qwen", hit("qwen3.5"))
        assertEquals("qwen", hit("qwen 3.6"))
        assertEquals("qwen", hit("qwen3.7"))
        assertEquals("qwen", hit("qwen3.8"))
        assertEquals("qwen", hit("qwen4"))
        // 小米 MiMo：裸 MIMO / 连字符型号 / 带网关前缀 / xiaomimimo 别名均命中 mimo
        assertEquals("mimo", hit("MIMO"))
        assertEquals("mimo", hit("mimo-v2-flash"))
        assertEquals("mimo", hit("xiaomi/mimo-v2-pro"))
        assertEquals("mimo", hit("xiaomimimo"))
        assertNull(hit("some-unknown-model"))
    }
}