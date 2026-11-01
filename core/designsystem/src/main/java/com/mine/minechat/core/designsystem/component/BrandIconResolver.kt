package com.mine.minechat.core.designsystem.component

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * 品牌图标类别：决定到 assets/icons 的哪个子目录匹配、用哪套匹配规则。
 *  - [Provider] 提供商：按提供商名称做 **精确 slug + 人工别名** 匹配；名称是用户自由文本，**不做正则、不做模糊子串**，
 *    未知一律回退首字母（`N` 不会再误中 `tencentcloud`）；
 *  - [Model] 模型：按模型 id **剔除最后一个 `/` 之前的内容**后的真实模型名匹配（`ms/deepseek-r1` → `deepseek-r1`；
 *    `/` 前是网关的溯源标签，不是模型本体），品牌正则 + 精确 + 别名，**不做模糊子串**（防 `phi` 误中 `pi`）；
 *  - [Tool] 工具：按工具注册名精确匹配（预留，搜索等工具图标）。
 */
enum class BrandIconType(val dir: String) {
    Provider("provider"),
    Model("model"),
    Tool("tools"),
}

/**
 * 品牌资产解析结果：[fileName] = 目录内成品文件名，[silhouette] = 是否剪影稿（颜色由文件自己声明为外部给，
 * 见 [isSilhouetteSvg]）——[BrandIcon] 据此决定"按主题着色"还是"原样固色"。
 */
data class BrandAsset(val fileName: String, val silhouette: Boolean)

/** 资产主题变体：`-on-light` / `-on-dark`（也兼容 `-light` / `-dark`）；base = 无后缀、两边通用的那份。 */
internal enum class AssetTheme { Base, Light, Dark }

internal data class AssetVariants(
    val base: String? = null,
    val light: String? = null,
    val dark: String? = null,
) {
    fun forTheme(darkTheme: Boolean): String? =
        if (darkTheme) dark ?: base else light ?: base
}

private class VariantBuilder {
    var base: String? = null
    var light: String? = null
    var dark: String? = null

    fun put(theme: AssetTheme, fileName: String) {
        when (theme) {
            AssetTheme.Base -> base = fileName
            AssetTheme.Light -> light = fileName
            AssetTheme.Dark -> dark = fileName
        }
    }

    fun build() = AssetVariants(base, light, dark)
}

internal data class ParsedAssetName(val key: String, val theme: AssetTheme)

/**
 * 品牌名 → 资产文件解析：按类别分别缓存 model / provider / tools 三个子目录的文件清单，
 * 各类别各走各的匹配链（见 [BrandIconType]），命中返回 [BrandAsset]，未命中返回 null（由上层兜底字母）。
 * Provider 只认精确 slug/别名；Model 才走有序品牌正则（对齐 MR `computeAIIconByName`：真实模型名
 * "gpt-4o"、"qwen-max" 命中各厂商关键词），两者不共用模糊匹配。
 */
object BrandIconResolver {
    @Volatile
    private var cached: Map<BrandIconType, Map<String, AssetVariants>>? = null

    /** 剪影判定缓存：assets 路径 → 是否剪影稿（每文件只读一次文本，之后零 IO）。 */
    private val silhouetteCache = ConcurrentHashMap<String, Boolean>()

    /**
     * 提供商/模型别名：只做**确定性**映射，不做子串。键/值都是 [normalize] 后的 slug；
     * 资产不存在时视为未命中，继续走字母兜底。
     */
    internal val aliases = mapOf(
        "claude" to "anthropic",
        "anthropicclaude" to "anthropic",
        "googlegemini" to "gemini",
        "tencent" to "tencentcloud",
        "tencenthunyuan" to "hunyuan",
        "openaicompatible" to "openai",
        "aliyun" to "alibabacloud",
        "阿里云" to "alibabacloud",
        "腾讯云" to "tencentcloud",
        "腾讯" to "tencentcloud",
        "混元" to "hunyuan",
        "baidu" to "baiducloud",
        "百度" to "baiducloud",
        "wenxin" to "baiducloud",
        "ernie" to "baiducloud",
        "huawei" to "huaweicloud",
        "华为云" to "huaweicloud",
    )

    fun resolve(context: Context, type: BrandIconType, name: String, darkTheme: Boolean = false): BrandAsset? {
        val fileName = resolveFileName(context, type, name, darkTheme) ?: return null
        return BrandAsset(fileName, silhouetteOf(context, type, fileName))
    }

    /** 兜底首字母：模型取剔除 `/` 前缀后真实名的首字符（`ms/deepseek` → D），其余取原名的首字符。 */
    fun fallbackLetter(type: BrandIconType, name: String): String {
        val base = if (type == BrandIconType.Model) name.substringAfterLast('/') else name
        return base.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString().orEmpty()
    }

    /** 命中即返回目录内文件名（不判剪影），未命中 null。 */
    private fun resolveFileName(context: Context, type: BrandIconType, name: String, darkTheme: Boolean): String? {
        val map = cacheFor(context)[type].orEmpty()
        val key = normalize(name)
        if (key.isEmpty()) return null
        fun fileFor(assetKey: String?): String? =
            assetKey?.let { map[it]?.forTheme(darkTheme) }

        when (type) {
            BrandIconType.Provider -> {
                // 提供商名是用户自由文本：只认精确 slug + 人工别名；未命中回退字母，绝不模糊猜测
                return fileFor(providerIconKeyFor(key, map.keys))
            }
            BrandIconType.Model -> {
                // 剔除最后一个 '/' 之前的内容：`ms/deepseek-r1` → `deepseek-r1`（'/ 前是网关溯源标签，非模型本体）
                val realName = name.substringAfterLast('/')
                val realKey = normalize(realName)
                if (realKey.isEmpty()) return null
                // 只做 正则 → 精确 → 别名；不做模糊子串（短品牌名会误伤，如 phi → pi）
                matchBrand(realName.lowercase())?.let { brand -> fileFor(normalize(brand))?.let { return it } }
                fileFor(realKey)?.let { return it }
                fileFor(aliases[realKey])?.let { return it }
                return null
            }
            BrandIconType.Tool -> {
                // 工具名是代码注册的固定标识：精确 + 别名即够
                fileFor(key)?.let { return it }
                fileFor(aliases[key])?.let { return it }
                return null
            }
        }
    }

    /**
     * 提供商图标键：精确 slug 优先，其次人工别名；两者都不在资产清单 = 未命中（回退首字母）。
     * 纯函数，JVM 可测；禁止在这里加任何模糊/子串/最长匹配。
     */
    internal fun providerIconKeyFor(key: String, availableKeys: Set<String>): String? {
        if (key in availableKeys) return key
        aliases[key]?.takeIf { it in availableKeys }?.let { return it }
        return null
    }

    /**
     * 剪影判定（读文件文本一次，进程内缓存）。读不到 / 解析异常 → 按"非剪影"兜底（= 原样固色）：
     * 失败方向要偏保守，宁可暗色下看不见也不能把品牌色抹掉。
     */
    private fun silhouetteOf(context: Context, type: BrandIconType, fileName: String): Boolean {
        val path = "icons/${type.dir}/$fileName"
        silhouetteCache[path]?.let { return it }
        val value = runCatching {
            context.assets.open(path).bufferedReader().use { isSilhouetteSvg(it.readText()) }
        }.getOrDefault(false)
        silhouetteCache[path] = value
        return value
    }

    /** 返回品牌对应的资产文件名基名（如 "claude" / "openai"），未命中返回 null；按 MR 顺序，靠前者更具体。 */
    private fun matchBrand(lower: String): String? = when {
        BRAND_OPENAI.containsMatchIn(lower) -> "openai"
        BRAND_GEMINI.containsMatchIn(lower) -> "gemini"
        BRAND_GOOGLE.containsMatchIn(lower) -> "google"
        BRAND_CLAUDE.containsMatchIn(lower) -> "claude"
        BRAND_ANTHROPIC.containsMatchIn(lower) -> "claude"
        BRAND_DEEPSEEK.containsMatchIn(lower) -> "deepseek"
        BRAND_QWEN.containsMatchIn(lower) -> "qwen"
        BRAND_GROK.containsMatchIn(lower) -> "grok"
        BRAND_XAI.containsMatchIn(lower) -> "xai"
        BRAND_DOUBAO.containsMatchIn(lower) -> "doubao"
        BRAND_OPENROUTER.containsMatchIn(lower) -> "openrouter"
        BRAND_ZHIPU.containsMatchIn(lower) -> "zhipu"
        BRAND_MISTRAL.containsMatchIn(lower) -> "mistral"
        BRAND_OLLAMA.containsMatchIn(lower) -> "ollama"
        BRAND_META.containsMatchIn(lower) -> "meta"
        BRAND_HUNYUAN.containsMatchIn(lower) -> "hunyuan"
        BRAND_GEMMA.containsMatchIn(lower) -> "gemma"
        BRAND_PERPLEXITY.containsMatchIn(lower) -> "perplexity"
        BRAND_MINIMAX.containsMatchIn(lower) -> "minimax"
        BRAND_KIMI.containsMatchIn(lower) -> "kimi"
        BRAND_MOONSHOT.containsMatchIn(lower) -> "moonshot"
        BRAND_STEP.containsMatchIn(lower) -> "stepfun"
        BRAND_INTERN.containsMatchIn(lower) -> "internlm"
        BRAND_COHERE.containsMatchIn(lower) -> "cohere"
        BRAND_CEREBRAS.containsMatchIn(lower) -> "cerebras"
        BRAND_NVIDIA.containsMatchIn(lower) -> "nvidia"
        BRAND_GROQ.containsMatchIn(lower) -> "groq"
        BRAND_SILICON.containsMatchIn(lower) -> "siliconcloud"
        BRAND_AIHUBMIX.containsMatchIn(lower) -> "aihubmix"
        BRAND_BYTEDANCE.containsMatchIn(lower) -> "bytedance"
        BRAND_ALIYUN.containsMatchIn(lower) -> "alibabacloud"
        BRAND_BAIDU.containsMatchIn(lower) -> "baidu"
        BRAND_GITHUB.containsMatchIn(lower) -> "github"
        BRAND_CLOUDFLARE.containsMatchIn(lower) -> "cloudflare"
        BRAND_AGNES.containsMatchIn(lower) -> "agnesai"
        else -> null
    }

    // ---- 品牌正则（对齐 MR AIIconMatcher，作用在 lowercased 原始名上） ----
    private val BRAND_OPENAI = Regex("(gpt|openai|o\\d)")
    private val BRAND_GEMINI = Regex("gemini|nano-banana")
    private val BRAND_GOOGLE = Regex("google")
    private val BRAND_CLAUDE = Regex("claude")
    private val BRAND_ANTHROPIC = Regex("anthropic")
    private val BRAND_DEEPSEEK = Regex("deepseek")
    private val BRAND_QWEN = Regex("qwen|qwq|qvq|tongyi")
    private val BRAND_GROK = Regex("grok")
    private val BRAND_XAI = Regex("xai")
    private val BRAND_DOUBAO = Regex("doubao")
    private val BRAND_OPENROUTER = Regex("openrouter")
    private val BRAND_ZHIPU = Regex("zhipu|glm|智谱")
    private val BRAND_MISTRAL = Regex("mistral")
    private val BRAND_OLLAMA = Regex("ollama")
    private val BRAND_META = Regex("meta\\b|(?<!o)llama")
    private val BRAND_HUNYUAN = Regex("hunyuan|tencent|混元")
    private val BRAND_GEMMA = Regex("gemma")
    private val BRAND_PERPLEXITY = Regex("perplexity")
    private val BRAND_MINIMAX = Regex("minimax")
    private val BRAND_KIMI = Regex("kimi")
    private val BRAND_MOONSHOT = Regex("moonshot|月之暗面")
    private val BRAND_STEP = Regex("stepfun|阶跃|step[- ]?\\d")
    private val BRAND_INTERN = Regex("intern|书生")
    private val BRAND_COHERE = Regex("cohere|command")
    private val BRAND_CEREBRAS = Regex("cerebras")
    private val BRAND_NVIDIA = Regex("nvidia")
    private val BRAND_GROQ = Regex("groq")
    private val BRAND_SILICON = Regex("silicon|硅基")
    private val BRAND_AIHUBMIX = Regex("aihubmix")
    private val BRAND_BYTEDANCE = Regex("bytedance|火山")
    private val BRAND_ALIYUN = Regex("aliyun|阿里云|百炼|bailian")
    private val BRAND_BAIDU = Regex("baidu|文心|wenxin|ernie")
    private val BRAND_GITHUB = Regex("github")
    private val BRAND_CLOUDFLARE = Regex("cloudflare")
    private val BRAND_AGNES = Regex("agnes")

    private fun cacheFor(context: Context): Map<BrandIconType, Map<String, AssetVariants>> =
        cached ?: load(context).also { cached = it }

    private fun load(context: Context): Map<BrandIconType, Map<String, AssetVariants>> =
        BrandIconType.entries.associateWith { type -> scanDir(context, "icons/${type.dir}") }

    /**
     * 扫描单个子目录：`slug[-color][-on-light|-on-dark|-light|-dark].svg` 归并为 key → 主题变体。
     * - 无主题后缀 = base（两边通用的单色/彩色图）；
     * - 主题后缀 = 只给对应背景用，**不参与动态注入**（内容若仍是 currentColor，仍按剪影着色）；
     * - `-color` 只是历史命名后缀，不参与决策。
     */
    private fun scanDir(context: Context, dir: String): Map<String, AssetVariants> {
        val files = runCatching { context.assets.list(dir)?.toList() }.getOrNull().orEmpty()
        val map = HashMap<String, VariantBuilder>()
        for (file in files) {
            if (!file.endsWith(".svg")) continue
            val parsed = parseAssetName(file) ?: continue
            map.getOrPut(parsed.key) { VariantBuilder() }.put(parsed.theme, file)
        }
        return map.mapValues { (_, builder) -> builder.build() }
    }

    internal fun parseAssetName(file: String): ParsedAssetName? {
        var stem = file.removeSuffix(".svg")
        val theme = when {
            stem.endsWith("-on-light") -> AssetTheme.Light.also { stem = stem.removeSuffix("-on-light") }
            stem.endsWith("-on-dark") -> AssetTheme.Dark.also { stem = stem.removeSuffix("-on-dark") }
            stem.endsWith("-light") -> AssetTheme.Light.also { stem = stem.removeSuffix("-light") }
            stem.endsWith("-dark") -> AssetTheme.Dark.also { stem = stem.removeSuffix("-dark") }
            else -> AssetTheme.Base
        }
        stem = stem.removeSuffix("-color")
        val key = normalize(stem)
        return if (key.isEmpty()) null else ParsedAssetName(key, theme)
    }

    private fun normalize(raw: String): String = raw.lowercase().filter { it.isLetterOrDigit() }
}