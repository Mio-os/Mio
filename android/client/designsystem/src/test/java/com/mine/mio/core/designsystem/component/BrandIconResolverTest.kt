package com.mine.mio.core.designsystem.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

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

    @Test
    fun `resolveStatic 零 Context 解析模型与提供商图标及剪影标记`() {
        assertEquals(
            BrandAsset("openai.svg", silhouette = true),
            BrandIconResolver.resolveStatic(BrandIconType.Model, "gpt-4o"),
        )
        assertEquals(
            BrandAsset("claude-color.svg", silhouette = false),
            BrandIconResolver.resolveStatic(BrandIconType.Model, "claude-sonnet-4"),
        )
        assertEquals(
            BrandAsset("kimi-on-light.svg", silhouette = false),
            BrandIconResolver.resolveStatic(BrandIconType.Model, "kimi-k2", darkTheme = false),
        )
        assertEquals(
            BrandAsset("kimi-on-dark.svg", silhouette = false),
            BrandIconResolver.resolveStatic(BrandIconType.Model, "kimi-k2", darkTheme = true),
        )
        assertEquals(
            BrandAsset("anthropic.svg", silhouette = true),
            BrandIconResolver.resolveStatic(BrandIconType.Provider, "Anthropic"),
        )
        assertNull(BrandIconResolver.resolveStatic(BrandIconType.Model, "unknown-brand-xyz"))
    }

    @Test
    fun `assetFingerprint 为 16 位小写十六进制 SHA-256 前缀`() {
        val fp = BrandIconResolver.assetFingerprint
        assertTrue(
            Regex("^[a-f0-9]{16}$").matches(fp),
            "Expected 16-char lowercase hex fingerprint, got: $fp",
        )
    }

    @Test
    fun `静态目录 silhouetteByPath 与磁盘 SVG 剪影算法完全一致且覆盖全部变体`() {
        val iconsDir = listOf(
            File("src/main/assets/icons"),
            File("client/designsystem/src/main/assets/icons"),
        ).firstOrNull { it.isDirectory }
        assertNotNull(iconsDir, "Expected icons asset directory to exist on disk")

        // Every variant entry in GeneratedBrandIconCatalog.variantsByType must exist in silhouetteByPath
        for ((type, byKey) in GeneratedBrandIconCatalog.variantsByType) {
            for ((key, variants) in byKey) {
                for (fileName in listOfNotNull(variants.base, variants.light, variants.dark)) {
                    val path = "icons/${type.dir}/$fileName"
                    assertTrue(
                        path in GeneratedBrandIconCatalog.silhouetteByPath,
                        "Missing silhouetteByPath entry for $type/$key -> $path",
                    )
                }
            }
        }

        // 100% parity between GeneratedBrandIconCatalog.silhouetteByPath and SvgSilhouette.kt on every SVG on disk
        val diskPaths = mutableSetOf<String>()
        for (type in BrandIconType.entries) {
            val sub = File(iconsDir, type.dir)
            if (!sub.isDirectory) continue
            val svgs = sub.listFiles { f -> f.isFile && f.name.endsWith(".svg") }.orEmpty().sortedBy { it.name }
            for (svg in svgs) {
                val path = "icons/${type.dir}/${svg.name}"
                diskPaths += path
                val expected = isSilhouetteSvg(svg.readText(Charsets.UTF_8))
                val actual = GeneratedBrandIconCatalog.silhouetteByPath[path]
                assertEquals(
                    expected,
                    actual,
                    "Silhouette parity mismatch for $path (Kotlin=$expected, generated=$actual)",
                )
            }
        }
        assertFalse(diskPaths.isEmpty(), "Expected at least one SVG icon on disk")
        assertEquals(diskPaths, GeneratedBrandIconCatalog.silhouetteByPath.keys)
    }
}
