package com.mine.minechat.feature.settings

/**
 * A2UI 试点演示脚本（0.9.1 协议信封）：手写的协议消息流，模拟 Agent 侧输出。
 * 结构 = createSurface → updateComponents（组件树）→ updateDataModel（数据），
 * 流式段 = namePatch（纯数据热更）+ appendedNote（组件树增量长出）。
 */
internal object A2uiDemoScript {
    const val SurfaceId = "demo_card"

    /** 库内 BasicCatalogV1 实际广播的目录 id（v0_9，alpha01 版 CatalogId 常量实测值） */
    const val CatalogUriPrimary = "https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"

    /** 0.9.1 规范示例用的目录 id（v0_9_1）——备选诊断位：若主目录被拒换它重建 */
    const val CatalogUriAlt = "https://a2ui.org/specification/v0_9_1/catalogs/basic/catalog.json"

    private const val Version = "v0.9.1"
    private val ColumnChildren = listOf("title", "desc", "divider", "hero_field", "roll_label", "roll_btn")

    /** 流式名称演进的剧本（纯数据补丁，不重发组件树） */
    val nameSequence = listOf("无名者·壹", "无名者·贰", "无名者·叁", "无名者·终")

    fun createSurface(catalogUri: String): String =
        """{"version":"$Version","createSurface":{"surfaceId":"$SurfaceId","catalogId":"$catalogUri"}}"""

    fun deleteSurface(): String =
        """{"version":"$Version","deleteSurface":{"surfaceId":"$SurfaceId"}}"""

    fun components(): String = """{"version":"$Version","updateComponents":{"surfaceId":"$SurfaceId","components":[$componentsBody]}}"""

    /** 初始数据：TextField 经 /hero/name 绑定取值 */
    fun initialData(): String =
        """{"version":"$Version","updateDataModel":{"surfaceId":"$SurfaceId","path":"/","value":{"hero":{"name":"无名者"}}}}"""

    fun namePatch(value: String): String =
        """{"version":"$Version","updateDataModel":{"surfaceId":"$SurfaceId","path":"/hero/name","value":"$value"}}"""

    /** 组件树增量长出：第 index 波在列尾追加一行 caption（列 children 重发全量 + 新节点） */
    fun appendedNote(index: Int): String {
        val children = (ColumnChildren + "note_$index").joinToString(",") { "\"$it\"" }
        val text = "流式追加：第 $index 波（组件树长出，非数据补丁）"
        return """{"version":"$Version","updateComponents":{"surfaceId":"$SurfaceId","components":[""" +
            """{"id":"col","component":"Column","children":[$children],"align":"stretch"},""" +
            """{"id":"note_$index","component":"Text","text":"$text","variant":"caption"}]}}"""
    }

    private val componentsBody = """
        {"id":"root","component":"Card","child":"col"},
        {"id":"col","component":"Column","children":["title","desc","divider","hero_field","roll_label","roll_btn"],"align":"stretch"},
        {"id":"title","component":"Text","text":"A2UI 试点卡","variant":"h2"},
        {"id":"desc","component":"Text","text":"本卡由协议消息流构建：组件树与数据模型分离，Agent 只发 JSON。","variant":"caption"},
        {"id":"divider","component":"Divider","axis":"horizontal"},
        {"id":"hero_field","component":"TextField","label":"角色名","value":{"path":"/hero/name"},"variant":"shortText"},
        {"id":"roll_label","component":"Text","text":"掷骰（d20）"},
        {"id":"roll_btn","component":"Button","child":"roll_label","variant":"primary","action":{"event":{"name":"roll_dice","context":{"hero":{"path":"/hero/name"}}}}}
    """.trimIndent()
}
