package com.mine.mio.core.contentui

import com.mine.mio.core.contentui.render.MarkdownDocumentOwners

/**
 * 节点切换时的 `client:contentui` 实体 ID 寻址缓存清理入口：
 * - 清空按 `documentKey` / `messageId` 寻址的 `MarkdownDocumentOwners` 与 `PreparedCodeOwners`；
 * - 保留 L0 纯内容寻址缓存（`MarkdownParseCache` / `HighlightLinesCache` / `CodeLineIndex` 等），跨节点安全共享。
 */
object ContentUiNodeCaches {
    fun clearOnNodeSwitch() {
        MarkdownDocumentOwners.clear()
        PreparedCodeOwners.clear()
        clearLoadedCodes()
    }
}
