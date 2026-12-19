package com.mine.mio.core.workenv.filecore

import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.model.WORKENV_READ_MAX_BYTES
import java.io.File

// 底座已上提至 core:model.text.FileWindowedTextSource，供本机工作区与远端缓存零重复共用。
internal typealias FileWindowedTextSource = com.mine.mio.core.model.text.FileWindowedTextSource

// 引擎内部的文件面失败异常：消息即给用户/AI 看的可读中文；
// 工具层 catch 后拼 ❌ 前缀回炉，用户侧仓库 catch 后按契约转 null/false。
class WorkEnvFileException(message: String) : IllegalArgumentException(message)

// 路径守卫：一切「相对路径 → 真实文件」的解析唯一落点。
// 拒空串/绝对路径；canonical 前缀包含校验，防 ../ 逃逸、symlink 逃逸与同前缀兄弟目录欺骗；
// 返回 null = 非法/越界，不抛异常。
object PathGuard {

    // 相对路径 → 根内真实文件；非法/越界 = null
    fun resolve(root: File, relPath: String): File? {
        val trimmed = relPath.trim()
        if (trimmed.isEmpty() || LocalPathSecurity.hasUnsafeUncOrDevicePrefix(trimmed) || LocalPathSecurity.hasNtfsAdsColon(trimmed)) {
            return null
        }
        val normalized = trimmed.replace('\\', '/')
        if (normalized.startsWith("/")) return null
        val rootCanon = root.canonicalFile
        val target = File(rootCanon, normalized).canonicalFile
        return if (isInside(rootCanon, target)) target else null
    }

    // 根自身也算「内」（== 分支），供调用方对已 canonical 的两个 File 直接复用判定；
    // 盘符根（C:\）与 POSIX 根（/）已以分隔符结尾，不得重复拼接分隔符。
    fun isInside(rootCanon: File, targetCanon: File): Boolean {
        val rootPath = rootCanon.path
        val targetPath = targetCanon.path
        if (targetPath == rootPath) return true
        val prefix = if (rootPath.endsWith(File.separator)) rootPath else rootPath + File.separator
        return targetPath.startsWith(prefix)
    }

    // 真实文件 → 相对根的 / 分隔路径（列表/搜索结果统一寻址；须为根内文件）
    fun relativeTo(root: File, file: File): String =
        file.canonicalFile.relativeTo(root.canonicalFile).path.replace(File.separatorChar, '/')
}

// WorkEnv 限额常量唯一权威；改任何数字 = 改产品口径，先过 design/功能/workenv/方案.md。
// 读取上限的对外契约值住 core:model 的 WORKENV_READ_MAX_BYTES，此处只是转发。
object WorkEnvLimits {
    // 单次文本读取上限（字节），超出头部截断 + truncated 标志
    const val READ_MAX_BYTES: Int = WORKENV_READ_MAX_BYTES

    // AI 单次写入上限（字节），超出直接拒绝
    const val WRITE_MAX_BYTES: Long = 2L * 1024 * 1024

    // 编辑器保存上限（字节）——与 AI 写入是两把尺子：
    // AI 一次生成几千字就够，2MB 限制是防止模型乱写撑爆磁盘；
    // 而用户在编辑器里打开一个 10MB 的日志/JSON 改一行再保存是正常需求，
    // 用 2MB 卡住等于「能打开不能存」＝数据丢失。这里的上限与 core:editor 的可编辑档对齐
    // （64MB 钳制值），实际可达大小由 EditorLimits 按堆动态算，本值只是最后一道物理护栏。
    const val EDITOR_WRITE_MAX_BYTES: Long = 64L * 1024 * 1024

    // 单次目录列表 / glob 默认返回上限（条）
    const val LIST_MAX_ENTRIES: Int = 500

    // glob 翻页扫描硬上限（条），配合 offset/head_limit 支持大目录翻页
    const val GLOB_HARD_CAP: Int = 5_000

    // 单次 grep 返回条数默认上限（head_limit 缺省值；对齐 ZCode Grep 默认 250）
    const val SEARCH_MAX_RESULTS: Int = 250

    // grep 引擎单次扫描命中硬顶（offset+head_limit 的钳制上限；护机底线）
    const val SEARCH_HARD_CAP: Int = 1_000

    // 搜索结果单行展示上限（字符，对齐 docs/specs/agent-limits.md），超出截断加省略号
    const val MAX_LINE_CHARS: Int = 500

    // workenv_read_file 单行展示上限（字符），超长压缩行按行内截断并显式标注
    const val READ_MAX_LINE_CHARS: Int = 4_000

    // 用户 SAF 导入单文件上限（字节）——与 AI 写入是两把尺子
    const val IMPORT_MAX_BYTES: Long = 20L * 1024 * 1024

    // 整包导出 zip 上限（字节），超出拒绝
    const val EXPORT_MAX_BYTES: Long = 20L * 1024 * 1024

    // grep 跳过的文件大小阈值（字节）：流式扫描放宽至 50MB，超限跳过且必须在结果头显式告警
    const val GREP_MAX_FILE_BYTES: Long = 50L * 1024 * 1024

    // Kotlin 回退引擎 multiline 全文扫描上限（字节）
    const val GREP_MULTILINE_MAX_BYTES: Long = 4L * 1024 * 1024

    // ripgrep 单次运行超时（毫秒），超时强杀并回落 Kotlin 引擎
    const val RG_TIMEOUT_MS: Long = 15_000

    // 能力探测 exec --version 超时（毫秒）
    const val PROBE_TIMEOUT_MS: Long = 3_000
}
