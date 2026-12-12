package com.mine.mio.core.designsystem.component

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

// 品牌图标类别：决定 assets/icons 子目录与匹配规则
//（Provider/Tool = 精确 slug + 人工别名；Model = 名字归一化后查别名表，一图标一规则）
enum class BrandIconType(val dir: String) {
    Provider("provider"),
    Model("model"),
    Tool("tools"),
}

// 品牌资产解析结果：fileName = 成品文件名，silhouette = 是否剪影稿（决定按主题着色还是原样固色）
data class BrandAsset(val fileName: String, val silhouette: Boolean)

// 资产主题变体：-on-light / -on-dark（兼容 -light / -dark）；base = 两边通用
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

// 品牌名 → 资产文件解析：按类别缓存三个子目录的文件清单，各类别各走各的匹配链，
// 命中返回 BrandAsset，未命中返回 null（上层兜底字母）
object BrandIconResolver {
    @Volatile
    private var cached: Map<BrandIconType, Map<String, AssetVariants>>? = null

    // 剪影判定缓存：assets 路径 → 是否剪影稿（每文件只读一次文本）
    private val silhouetteCache = ConcurrentHashMap<String, Boolean>()

    // 提供商/工具别名（模型不走这张表，见 MODEL_ICON_ALIASES）：只做确定性映射，不做子串；键/值都是 normalize 后的 slug
    internal val aliases = mapOf(
        "claude" to "anthropic",
        "anthropicclaude" to "anthropic",
        "googlegemini" to "gemini",
        "tencent" to "tencentcloud",
        "tencenthunyuan" to "hunyuan",
        "openaicompatible" to "openai",
        "openai兼容" to "openai",
        "openaiimages" to "openai",
        "aliyun" to "alibabacloud",
        "阿里云" to "alibabacloud",
        "阿里云百炼" to "bailian",
        "百炼" to "bailian",
        "火山方舟" to "doubao",
        "火山引擎" to "doubao",
        "豆包" to "doubao",
        "豆包语音" to "doubao",
        "小米" to "xiaomimimo",
        "小米mimo" to "xiaomimimo",
        "mimo" to "xiaomimimo",
        "阶跃星辰" to "stepfun",
        "腾讯云" to "tencentcloud",
        "腾讯" to "tencentcloud",
        "混元" to "hunyuan",
        "baidu" to "baiducloud",
        "百度" to "baiducloud",
        "wenxin" to "baiducloud",
        "ernie" to "baiducloud",
        "huawei" to "huaweicloud",
        "华为云" to "huaweicloud",
        "英伟达" to "nvidia",
        "nv" to "nvidia",
        "nim" to "nvidia",
        "nvidianim" to "nvidia",
        "nvidiabuild" to "nvidia",
    )

    fun resolve(context: Context, type: BrandIconType, name: String, darkTheme: Boolean = false): BrandAsset? {
        val fileName = resolveFileName(context, type, name, darkTheme) ?: return null
        return BrandAsset(fileName, silhouetteOf(context, type, fileName))
    }

    // 兜底首字母：模型取剔除 `/` 前缀后真实名的首字符
    fun fallbackLetter(type: BrandIconType, name: String): String {
        val base = if (type == BrandIconType.Model) name.substringAfterLast('/') else name
        return base.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString().orEmpty()
    }

    // 命中即返回目录内文件名（不判剪影），未命中 null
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
                // 模型名归一化（剥前缀 → 截到首个非字母数字字符 → 小写）后查别名表；
                // 不做正则、不做子串、不做模糊匹配（规则即数据，见 MODEL_ICON_ALIASES）
                val modelKey = modelKeyOf(name)
                if (modelKey.isEmpty()) return null
                return fileFor(modelIconKeyFor(modelKey, map.keys))
            }
            BrandIconType.Tool -> {
                // 工具名是代码注册的固定标识：精确 + 别名即够
                fileFor(key)?.let { return it }
                fileFor(aliases[key])?.let { return it }
                return null
            }
        }
    }

    // 提供商图标键：精确 slug 优先，其次人工别名；都不在资产清单 = 未命中。
    // 纯函数，JVM 可测；禁止加任何模糊/子串/最长匹配
    internal fun providerIconKeyFor(key: String, availableKeys: Set<String>): String? {
        if (key in availableKeys) return key
        aliases[key]?.takeIf { it in availableKeys }?.let { return it }
        return null
    }

    // 剪影判定（读文件文本一次，进程内缓存）；读不到/异常按「非剪影」兜底
    private fun silhouetteOf(context: Context, type: BrandIconType, fileName: String): Boolean {
        val path = "icons/${type.dir}/$fileName"
        silhouetteCache[path]?.let { return it }
        val value = runCatching {
            context.assets.open(path).bufferedReader().use { isSilhouetteSvg(it.readText()) }
        }.getOrDefault(false)
        silhouetteCache[path] = value
        return value
    }

    // 模型名归一化（模型图标的唯一匹配入口）：
    // 1) 只保留最后一个 '/' 之后 —— 任意多级网关前缀都能剥（xxx/yyyy/zai-org/GLM-5.3-Flash → GLM-5.3-Flash）
    // 2) 从首字符起连续取「英文字母 / 数字」，撞到第一个别的字符即停（不枚举连接符：横杠/点/下划线/空格谁挡停谁）
    // 3) 小写
    // 例：GLM-5.3-Flash → GLM → glm；GPT-4o → GPT → gpt；hy3 → hy3；hybrid → hybrid（不截断）
    internal fun modelKeyOf(name: String): String {
        val tail = name.substringAfterLast('/')
        val head = tail.takeWhile { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
        return head.lowercase()
    }

    // 模型图标匹配：归一化名与某图标的别名集合任一成员**完全相等** ⇒ 该图标；
    // 别名表未命中则按图标基名 1:1（即「没说的一律 1:1」）。
    // 纯函数，JVM 可测；禁止加任何正则 / 子串 / 前缀 / 最长匹配
    internal fun modelIconKeyFor(key: String, availableKeys: Set<String>): String? {
        if (key.isEmpty()) return null
        MODEL_ICON_ALIASES.entries.firstOrNull { key in it.value }?.let { entry ->
            if (entry.key in availableKeys) return entry.key
        }
        return key.takeIf { it in availableKeys }
    }

    // 模型图标别名表（单一权威源）：key = 图标文件名基名（已去 -color / -on-dark / -on-light 后缀），
    // value = 该图标额外认的模型名。图标自己的基名天然命中，此表只增补「同一个图标的其它叫法」。
    // ⚠ 别名只准写字面英文/数字：归一化会把中文起点截成空串（混元 这类中文名永远命不中）。
    internal val MODEL_ICON_ALIASES: Map<String, Set<String>> = mapOf(
        // 混元：HY3 / HY4 两个短型号 + 腾讯系旧名，共用同一枚图标（裸 hy 不登记——hybrid 之类不得被带走）
        "hunyuan" to setOf("hy3", "hy4", "tencent"),
        // OpenAI：GPT 系只认 gpt 一条（o1/o3 这类型号名不单独登记，命中不了就回落首字母）
        "openai" to setOf("gpt"),
        // AgnesAI：agnes 是同一家的短写法
        "agnesai" to setOf("agnes"),
        // Qwen：版本号粘在品牌词上的命名族（qwen3/qwen3.5/qwen3.7/qwen3.8 剥完都是 qwen3；qwen 3.6 剥完是 qwen 本身）
        "qwen" to setOf("qwen3", "qwen4"),
        // 小米 MiMo：基名 mimo 天然命中；兼容 xiaomimimo 写法
        "mimo" to setOf("xiaomimimo"),
    )

    private fun cacheFor(context: Context): Map<BrandIconType, Map<String, AssetVariants>> =
        cached ?: load(context).also { cached = it }

    private fun load(context: Context): Map<BrandIconType, Map<String, AssetVariants>> =
        BrandIconType.entries.associateWith { type -> scanDir(context, "icons/${type.dir}") }

    // 扫描单个子目录：`slug[-color][-on-light|-on-dark|-light|-dark].svg` 归并为 key → 主题变体；
    // 无主题后缀 = base，主题后缀只给对应背景用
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