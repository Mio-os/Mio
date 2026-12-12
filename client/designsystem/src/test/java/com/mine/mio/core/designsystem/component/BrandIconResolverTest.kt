package com.mine.mio.core.designsystem.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// Provider 图标匹配：只认精确 slug + 人工别名；短名/自由文本不得被模糊子串带走
class BrandIconResolverTest {

    private val assets = setOf(
        "tencentcloud", "hunyuan", "openai", "gemini", "anthropic",
        "google", "alibabacloud", "baiducloud", "aws", "azure",
        "bailian", "doubao", "xiaomimimo",
        "comfyui", "elevenlabs", "fishaudio", "nvidia",
    )

    @Test
    fun `单字符 N 不命中任何图标`() {
        assertNull(BrandIconResolver.providerIconKeyFor("n", assets))
    }

    @Test
    fun `短名 AI 不命中任何图标`() {
        assertNull(BrandIconResolver.providerIconKeyFor("ai", assets))
    }

    @Test
    fun `精确 slug 直接命中`() {
        assertEquals("tencentcloud", BrandIconResolver.providerIconKeyFor("tencentcloud", assets))
        assertEquals("openai", BrandIconResolver.providerIconKeyFor("openai", assets))
        assertEquals("google", BrandIconResolver.providerIconKeyFor("google", assets))
    }

    @Test
    fun `腾讯云与腾讯云混元走确定性别名`() {
        assertEquals("tencentcloud", BrandIconResolver.providerIconKeyFor("tencent", assets))
        assertEquals("tencentcloud", BrandIconResolver.providerIconKeyFor("腾讯云", assets))
        assertEquals("hunyuan", BrandIconResolver.providerIconKeyFor("tencenthunyuan", assets))
    }

    @Test
    fun `兼容名与云厂商别名命中`() {
        assertEquals("openai", BrandIconResolver.providerIconKeyFor("openaicompatible", assets))
        assertEquals("anthropic", BrandIconResolver.providerIconKeyFor("claude", assets))
        assertEquals("alibabacloud", BrandIconResolver.providerIconKeyFor("阿里云", assets))
        assertEquals("bailian", BrandIconResolver.providerIconKeyFor("阿里云百炼", assets))
        assertEquals("doubao", BrandIconResolver.providerIconKeyFor("火山方舟", assets))
        assertEquals("doubao", BrandIconResolver.providerIconKeyFor("豆包语音", assets))
        assertEquals("xiaomimimo", BrandIconResolver.providerIconKeyFor("小米", assets))
        assertEquals("xiaomimimo", BrandIconResolver.providerIconKeyFor("小米mimo", assets))
        assertEquals("xiaomimimo", BrandIconResolver.providerIconKeyFor("mimo", assets))
        assertEquals("comfyui", BrandIconResolver.providerIconKeyFor("comfyui", assets))
        assertEquals("elevenlabs", BrandIconResolver.providerIconKeyFor("elevenlabs", assets))
        assertEquals("fishaudio", BrandIconResolver.providerIconKeyFor("fishaudio", assets))
        assertEquals("baiducloud", BrandIconResolver.providerIconKeyFor("百度", assets))
        assertEquals("nvidia", BrandIconResolver.providerIconKeyFor("英伟达", assets))
        assertEquals("nvidia", BrandIconResolver.providerIconKeyFor("nv", assets))
        assertEquals("nvidia", BrandIconResolver.providerIconKeyFor("nvidianim", assets))
    }

    @Test
    fun `未知自由文本回退 null`() {
        assertNull(BrandIconResolver.providerIconKeyFor("myprovider", assets))
    }

    @Test
    fun `主题后缀解析为同一 slug 的明暗变体`() {
        assertEquals(
            ParsedAssetName("kimi", AssetTheme.Dark),
            BrandIconResolver.parseAssetName("kimi-on-dark.svg"),
        )
        assertEquals(
            ParsedAssetName("kimi", AssetTheme.Light),
            BrandIconResolver.parseAssetName("kimi-on-light.svg"),
        )
        assertEquals(
            ParsedAssetName("kimi", AssetTheme.Light),
            BrandIconResolver.parseAssetName("kimi-color-light.svg"),
        )
        assertEquals(
            ParsedAssetName("deepseek", AssetTheme.Base),
            BrandIconResolver.parseAssetName("deepseek-color.svg"),
        )
    }

    @Test
    fun `主题变体优先于 base 缺失则回退 base`() {
        val variants = AssetVariants(
            base = "kimi-color.svg",
            light = "kimi-on-light.svg",
            dark = "kimi-on-dark.svg",
        )
        assertEquals("kimi-on-light.svg", variants.forTheme(darkTheme = false))
        assertEquals("kimi-on-dark.svg", variants.forTheme(darkTheme = true))
        assertEquals("kimi-color.svg", AssetVariants(base = "kimi-color.svg").forTheme(darkTheme = false))
        assertNull(AssetVariants(light = "kimi-on-light.svg").forTheme(darkTheme = true))
    }
}
