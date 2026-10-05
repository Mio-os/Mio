package com.mine.minechat.core.workenv.filecore

import com.mine.minechat.core.model.WORKENV_READ_MAX_BYTES

/**
 * WorkEnv 限额常量唯一权威（方案 D6；读取上限的对外契约值住 core:model 的
 * [WORKENV_READ_MAX_BYTES]——domain 接口默认参数要引用它，此处只是同一来源的转发）。
 * 改任何数字 = 改产品口径，先过 `design/功能/workenv/方案.md` §1 D6。
 */
object WorkEnvLimits {
    /** 单次文本读取上限（字节），超出头部截断 + truncated 标志。 */
    const val READ_MAX_BYTES: Int = WORKENV_READ_MAX_BYTES

    /** AI 单次写入上限（字节），超出直接拒绝。 */
    const val WRITE_MAX_BYTES: Long = 2L * 1024 * 1024

    /** 单次目录列表 / glob 结果上限（条）。 */
    const val LIST_MAX_ENTRIES: Int = 500

    /** 单次 grep 命中上限（条）。 */
    const val SEARCH_MAX_RESULTS: Int = 100

    /** 搜索结果单行展示上限（字符），超出截断加省略号。 */
    const val MAX_LINE_CHARS: Int = 200

    /** 用户 SAF 导入单文件上限（字节）——与 AI 写入是两把尺子（方案 D12）。 */
    const val IMPORT_MAX_BYTES: Long = 20L * 1024 * 1024

    /** 整包导出 zip 上限（字节），超出拒绝。 */
    const val EXPORT_MAX_BYTES: Long = 20L * 1024 * 1024

    /** grep 跳过的文件大小阈值（字节），二进制/大文件防线。 */
    const val GREP_MAX_FILE_BYTES: Long = WORKENV_READ_MAX_BYTES.toLong()

    /** ripgrep 单次运行超时（毫秒），超时 destroyForcibly 并回落 Kotlin 引擎。 */
    const val RG_TIMEOUT_MS: Long = 15_000

    /** 能力探测 exec --version 超时（毫秒）。 */
    const val PROBE_TIMEOUT_MS: Long = 3_000
}
