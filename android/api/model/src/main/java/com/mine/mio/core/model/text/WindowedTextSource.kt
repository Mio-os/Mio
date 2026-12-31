package com.mine.mio.core.model.text

// 窗口化文本源（M1.5 只读档的地基）：大文件**按行窗口**读取，绝不整份进内存。
//
// 为什么要有这一层：编辑器分块虚拟化解决的是「排版成本」，但读文件仍是整份 decode，
// 一个 200MB 日志光转成 String 就要 400MB 堆——先 OOM 在读取，根本走不到排版。
// 所以「能看 200MB」的前提是读取也必须窗口化。
//
// 住 api:model 的理由：实现方在 platform:container（要 File IO），消费方在 client:editor（要渲染），
// 两边都不该反向依赖对方；纯接口放中间零成本。core:model 是纯 Kotlin，接口不引入任何依赖。
interface WindowedTextSource {

    // 文件总字节数（状态栏与容量判定用）
    val totalBytes: Long

    // 检测到的编码名（保存/显示用；只读档不保存，但状态栏要显示）
    val encodingName: String

    // 全文件总行数（建索引时流式扫出，不依赖把文件读进来）
    val lineCount: Int

    // 读 [fromLine, toLine) 的行（0 起，半开区间）。
    // 越界自动收窄；返回条数可能少于请求（到文件尾）。**不允许抛异常**——
    // 读失败返回空列表，由调用方按「这一页是空的」处理。
    fun readLines(fromLine: Int, toLine: Int): List<String>

    // 释放（当前实现每次读取自开自关，无常驻资源，留作将来加缓存的口子）
    fun close()
}
