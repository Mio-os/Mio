package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity

/**
 * 会话消息树重组的两个纯函数（2026-09-25 性能整改自 [MessageRepositoryImpl] 拆出）。
 *
 * 语义（ChatGPT 式分叉树）：孩子的 `parent_id` 指向「具体版本行」（**不是**组代表）——
 * 遍历：从根出发 → 每轮取同 swipe 组里 `is_selected` 的版本 = 该轮代表 → 沿代表**自身 id** 找下一轮孩子。
 * 因此左右切换版本 = 切换整棵下游子树（每个版本各挂各的孩子），`is_selected` 即落库的分支指针。
 * 同一版本下多孩子（罕见 fork）恒取最早一支；`visited` 兜底防环。
 *
 * ⚠ **O(n) 重写**：旧版在 while 循环里两次 `rows.filter {}` 全表扫 ⇒ O(n²)（200 条即 4 万次比较，
 * 且每轮重分配两个 List）。现改为预先建两张索引表，逐轮只做 O(1) 查表；**语义逐字保真**，
 * 旧算法副本留在 `TimelineFlattenTest` 作 oracle 对随机树逐项对拍。需保真的细节：
 *  - 根检测三级回退（含第三级「返回全部行按 createdAt 升序」而**非空表**）；
 *  - 代表 = `is_selected` 那条，无则 `versionIndex` 最小 —— 平局取**首个**；
 *  - 孩子 = 挂在**代表行自身 id** 下的 createdAt 最小者 —— ⚠ 必须用严格 `<` 的单行 reduce，
 *    因为调用方传入的行**不保证 createdAt 有序**（根检测兜底与测试用例都会乱序），
 *    写成「桶内首个」会取错分支；
 *  - `visited` 只记 [current] 的 id（**不是** rep 的 id）—— 逐字保真；代价是脏数据（同组自环）下
 *    可能产出**重复行**，由 [MessageRepositoryImpl.getTimeline] 出口的 `distinctBy` 兜住
 *    （重复 id 会让 LazyColumn 的 key 冲突直接崩溃）。
 */
internal fun flattenTimeline(rows: List<MessageEntity>): List<MessageEntity> {
    if (rows.isEmpty()) return emptyList()

    // 根检测三级回退（逐字对齐旧实现：parentId==null → 孤儿父（父不在表中）→ 无根则全量按时间序）
    val ids = HashSet<String>(rows.size)
    for (r in rows) ids.add(r.id)
    var root: MessageEntity? = null
    for (r in rows) {
        if (r.parentId == null) {
            root = r
            break
        }
    }
    if (root == null) {
        for (r in rows) {
            val p = r.parentId
            if (p != null && p !in ids) {
                root = r
                break
            }
        }
    }
    if (root == null) return rows.sortedBy { it.createdAt }

    // 两张索引表一趟建齐：按组（解析代表）、按父（该父下 createdAt 最早的孩子）
    val byGroup = HashMap<String, MutableList<MessageEntity>>()
    val firstChildOf = HashMap<String, MessageEntity>()
    for (r in rows) {
        byGroup.getOrPut(r.swipeGroupId ?: r.id) { ArrayList(1) }.add(r)
        val p = r.parentId
        if (p != null) {
            val c = firstChildOf[p]
            // 严格 `<`：平局保留先遇到的那条（= 旧 minByOrNull 的平局规则），故不可写成桶内首个
            if (c == null || r.createdAt < c.createdAt) firstChildOf[p] = r
        }
    }

    val result = ArrayList<MessageEntity>(rows.size)
    val visited = HashSet<String>()
    var current: MessageEntity? = root
    while (current != null && visited.add(current.id)) {
        val group = byGroup[current.swipeGroupId ?: current.id]
        val rep = resolveRepresentative(group, current)
        result.add(rep)
        // 孩子挂在「当前选中版本行」上（ChatGPT 式分叉）；byParent 与 byGroup 正交，
        // 故同组多版本各挂不同 parent 时互不干扰（多孩子取最早）
        current = firstChildOf[rep.id]
    }
    return result
}

/**
 * 同组**代表**的解析规则（[flattenTimeline] 每轮决定「下一跳按谁的 id 找孩子」时用；`insertSummary` 的门卫也用）。
 * 规则逐字沿用旧实现：有 `is_selected` 取之（平局取**首个**），无则取 `versionIndex` 最小者，再否则回落 [fallback]。
 *
 * ⚠ **抽成函数而非让调用方各写一遍**：`MessageRepositoryImpl.insertSummary` 要判的正是「折叠落点是否真的是
 * 遍历会走到的那一行」，判据必须与遍历**同源** —— 两边各写一份，任一侧改了另一边既不报错也不失败，
 * 门卫就成了一张空头支票（摘要放进去了、遍历却不走那条），而这正是压缩**静默失效**的形态。
 *
 * [fallback] 只在 `group` 为空/为 null 时生效：遍历侧由 `byGroup` 保证非空，留着是为了保真旧行为。
 */
internal fun resolveRepresentative(group: List<MessageEntity>?, fallback: MessageEntity): MessageEntity =
    group?.firstOrNull { it.isSelected } ?: group?.minByOrNull { it.versionIndex } ?: fallback

/**
 * 版本图：每个消息 id → 其同轮全部版本 id（按 `versionIndex` 升序）。
 * ⚠ 键是**组内每个 id**（不是只映射组代表）—— 与旧 `versionIdsByMessage` 逐字等价
 * （旧实现 `flatMap { (_, ids) -> ids.map { it to ids } }`）。消费方会拿任意版本 id 查
 * （`MessageList` 渲染的是代表、`MessageActions` 用 `indexOf` 定位），保持每 id 一份最稳。
 * 每组内 `sortedBy` 是稳定排序 ⇒ `versionIndex` 平局时保持 rows 顺序（与旧实现一致）。
 */
internal fun buildVersions(rows: List<MessageEntity>): Map<String, List<String>> {
    if (rows.isEmpty()) return emptyMap()
    val byGroup = HashMap<String, MutableList<MessageEntity>>()
    for (r in rows) byGroup.getOrPut(r.swipeGroupId ?: r.id) { ArrayList(1) }.add(r)
    val out = HashMap<String, List<String>>(byGroup.size * 2)
    for (group in byGroup.values) {
        val groupIds = group.sortedBy { it.versionIndex }.map { it.id }
        for (id in groupIds) out[id] = groupIds
    }
    return out
}