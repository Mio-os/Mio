package com.mine.minechat.core.editor.source

// 编辑会话注册表（跨 NavEntry 找到"同一份数据"的唯一通道）。
//
// 用途：输入框放大 → 进独立编辑器路由。编辑器与宿主是两个 NavEntry，
// 各自有独立 ViewModelStore，互相取不到对方的 VM。这个注册表负责把宿主的
// EditorSource 按 sessionId 交给编辑器 —— 路由只传一个可序列化的 id，
// 真实对象住在这里（内存，进程内）。
//
// 生命周期铁律（2026-11-14 拍板，详见审计文档）：
//   ① **作用域 = NavHost，不是进程单例**：由 NavHost 持有，避免多 NavHost 串会话
//      与漏清理导致 VM 永久滞留。
//   ② **注册 = 宿主跳转前**，注销 = **NavEntry 真正 Pop 时**。
//      绝不能在宿主页的 DisposableEffect 里注销 —— 宿被编辑器遮挡时会离开
//      Composition，那时注销 = 编辑器刚打开就取不到 Source（功能直接不可用）。
//   ③ **get() 幂等**，不用消费式 take()：Activity 重建后编辑器会重新组合，
//      它会再次 get 同一个 session；take 语义会让第二次取不到。
//
// 实现刻意做成普通类而非 object：调用方（NavHost）负责持有单实例。
class EditorSessionRegistry {

    private val sessions = mutableMapOf<String, Entry>()

    // 一条会话：数据源 + 创建它的宿主 Entry 标识（contentKey）。
    // 记宿主标识是为了「宿主被 Pop ⇒ 它的会话一并失效」，避免编辑器拿着
    // 已经销毁的宿主 VM 引用继续写。
    private class Entry(
        val source: EditorSource,
        val hostKey: Any?,
    )

    fun register(sessionId: String, source: EditorSource, hostKey: Any? = null) {
        sessions[sessionId] = Entry(source, hostKey)
    }

    // 幂等查询：Activity 重建后编辑器重新组合可再次取到同一个 Source
    fun get(sessionId: String): EditorSource? = sessions[sessionId]?.source

    // 显式移除（编辑器 Pop 时由宿主清理，或宿主自己收尾）
    fun remove(sessionId: String) {
        sessions.remove(sessionId)
    }

    // 宿主 Entry 被 Pop 时清理它创建的全部会话（防止编辑器拿着失效 VM 继续写）
    fun removeByHost(hostKey: Any) {
        sessions.entries.removeAll { it.value.hostKey == hostKey }
    }

    // 诊断/测试用：当前会话数
    fun size(): Int = sessions.size
}
