package com.mine.minechat.core.model

// A2UI（Gen-UI 卡片通道）协议常量：哨兵标签的唯一权威。
// 消费方 = core:a2ui（流分裂器/信封读取器）、core:agent（part 落树）、feature:chat（派生判据）。
// wire = v0.9.1 信封 + v0_9 basic catalog（androidx.a2ui alpha 实测口径，方案档案 D6）。
object A2uiProtocol {
    /** Direct JSON 格式的开哨兵标签（正文里包裹信封数组） */
    const val OPEN_TAG = "<a2ui-json>"

    /** 闭哨兵标签；part.raw 以此结尾 = 块完整闭合（closed 推导判据） */
    const val CLOSE_TAG = "</a2ui-json>"

    /** createSurface 用的目录 id（androidx BasicCatalogV1 实测广播值，v0_9 URI） */
    const val BASIC_CATALOG_ID = "https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"
}
