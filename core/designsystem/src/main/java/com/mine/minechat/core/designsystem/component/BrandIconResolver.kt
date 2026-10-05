package com.mine.minechat.core.designsystem.component

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * 品牌图标类别：决定到 assets/icons 的哪个子目录匹配、用哪套匹配规则。
 *  - [Provider] 提供商：按提供商名称匹配（正则 → 精确 → 别名 → 模糊子串容错，名称是用户自由起的多词文本）；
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

/**
 * 品牌名 → 资产文件解析：按类别分别缓存 model / provider / tools 三个子目录的文件清单，
 * 各类别各走各的匹配链（见 [BrandIconType]），命中返回 [BrandAsset]，未命中返回 null（由上层兜底字母）。
 * 模型正则层对齐 MR `computeAIIconByName`：真实模型名（如 "gpt-4o"、"qwen-max"）命中各厂商关键词，
 * 让同一提供商下不同厂商的模型各显示各的品牌图标。
 */
object BrandIconResolver {
    @Volatile
    private var cached: Map<BrandIconType, Map<String, String>>? = null

    /** 剪影判定缓存：assets 路径 → 是否剪影稿（每文件只读一次文本，之后零 IO）。 */
    private val silhouetteCache = ConcurrentHashMap<String, Boolean>()

    private val aliases = mapOf(
        "anthropic" to "claude",
        "googlegemini" to "gemini",
        "google" to "gemini",
    )

    fun resolve(context: Context, type: BrandIconType, name: String): BrandAsset? {
        val fileName = resolveFileName(context, type, name) ?: return null
        return BrandAsset(fileName, silhouetteOf(context, type, fileName))
    }

    /** 兜底首字母：模型取剔除 `/` 前缀后真实名的首字符（`ms/deepseek` → D），其余取原名的首字符。 */
    fun fallbackLetter(type: BrandIconType, name: String): String {
        val base = if (type == BrandIconType.Model) name.substringAfterLast('/') else name
        return base.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString().orEmpty()
    }

    /** 命中即返回目录内文件名（不判剪影），未命中 null。 */
    private fun resolveFileName(context: Context, type: BrandIconType, name: String): String? {
        val map = cacheFor(context)[type].orEmpty()
        val key = normalize(name)
        if (key.isEmpty()) return null

        when (type) {
            BrandIconType.Provider -> {
                // 提供商名是用户自由起的多词文本（如 "OpenAI Compatible"）：正则 → 精确 → 别名 → 模糊子串
                matchBrand(name.lowercase())?.let { brand -> map[normalize(brand)]?.let { return it } }
                map[key]?.let { return it }
                aliases[key]?.let { alias -> map[alias]?.let { return it } }
                return fuzzyContains(key, map)
            }
            BrandIconType.Model -> {
                // 剔除最后一个 '/' 之前的内容：`ms/deepseek-r1` → `deepseek-r1`（'/ 前是网关溯源标签，非模型本体）
                val realName = name.substringAfterLast('/')
                val realKey = normalize(realName)
                if (realKey.isEmpty()) return null
                // 只做 正则 → 精确 → 别名；不做模糊子串（短品牌名会误伤，如 phi → pi）
                matchBrand(realName.lowercase())?.let { brand -> map[normalize(brand)]?.let { return it } }
                map[realKey]?.let { return it }
                aliases[realKey]?.let { alias -> map[alias]?.let { return it } }
                return null
            }
            BrandIconType.Tool -> {
                // 工具名是代码注册的固定标识：精确 + 别名即够
                map[key]?.let { return it }
                aliases[key]?.let { alias -> map[alias]?.let { return it } }
                return null
            }
        }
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

    /** 模糊：文件名与查询名相互包含，取最长者（提供商名容错用，如 "OpenAI Compatible" → openai）。 */
    private fun fuzzyContains(key: String, map: Map<String, String>): String? {
        var best: Map.Entry<String, String>? = null
        for (entry in map.entries) {
            val k = entry.key
            if (k.isNotEmpty() && (k in key || key in k)) {
                if (best == null || k.length > best.key.length) best = entry
            }
        }
        return best?.value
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

    private fun cacheFor(context: Context): Map<BrandIconType, Map<String, String>> =
        cached ?: load(context).also { cached = it }

    private fun load(context: Context): Map<BrandIconType, Map<String, String>> =
        BrandIconType.entries.associateWith { type -> scanDir(context, "icons/${type.dir}") }

    /**
     * 扫描单个子目录：文件名（去 `.svg`、去历史遗留 `-color` 后缀）归一化为 key → 完整文件名。
     * 兼容说明：`-color` 后缀**不参与任何渲染决策**（着色由文件内容判定，见 [isSilhouetteSvg]），
     * 这里剥掉只是让 `x.svg` 与 `x-color.svg` 归一成同一个 key；现存文件里没有这种重名对，此剥离为空转。
     */
    private fun scanDir(context: Context, dir: String): Map<String, String> {
        val files = runCatching { context.assets.list(dir)?.toList() }.getOrNull().orEmpty()
        val map = HashMap<String, String>()
        for (file in files) {
            if (!file.endsWith(".svg")) continue
            val key = normalize(file.removeSuffix(".svg").removeSuffix("-color"))
            if (key.isEmpty()) continue
            map[key] = file
        }
        return map
    }

    private fun normalize(raw: String): String = raw.lowercase().filter { it.isLetterOrDigit() }
}