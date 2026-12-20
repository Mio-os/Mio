package com.mine.mio.core.workenv.filecore

import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.text.TextCodec
import com.mine.mio.core.model.text.TextEncoding
import com.mine.mio.core.workenv.env.EnvironmentRootView
import java.io.ByteArrayOutputStream
import java.io.File

// 容器根视图（UI 全权限视野）：把容器里看到的 `/` 映射回宿主真实文件。
// /workspace 与 /tmp 是 proot 注入的挂载点（磁盘上不存在），浏览时转发到真实目录；
// 系统目录同样可写可删（不对人设防）；`..` 上跳最多到视图根，不越出 env 目录。
private const val BINARY_SNIFF_BYTES = 8192

internal class ContainerRootView(
    private val envDir: File,
    private val rootfsDir: File = File(envDir, "rootfs"),
    private val filesDir: File? = File(envDir, "files"),
    private val tmpDir: File = File(envDir, "tmp"),
    // 外部根（全局公共存储 / 子集）；null = 未开启
    private val externalDir: File? = null,
) : EnvironmentRootView {

    companion object {
        // 容器内挂载点（与 ProotCommand.WORKSPACE_DIR / TMP_DIR 保持一致）
        const val WORKSPACE = "workspace"
        const val TMP = "tmp"
        // 外部根虚拟挂载点（UI 与 AI 的 ext/ 前缀一致）
        const val EXT = "ext"
    }

    // 视图相对路径 → 宿主真实 File（不校验、不拒绝：UI 全权限）；relPath 为空 = 视图根
    fun resolve(relPath: String): File {
        val segs = relPath.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        // `..` 只在本视图内回退，最多退到视图根（不退到 envDir 之外）
        val stack = ArrayDeque<String>()
        segs.forEach { seg ->
            if (seg == "..") { if (stack.isNotEmpty()) stack.removeLast() } else stack.addLast(seg)
        }
        val head = stack.firstOrNull()
        // 挂载点转发：/workspace/* → files/*，/tmp/* → tmp/*
        val (base, rest) = when (head) {
            WORKSPACE -> (filesDir ?: throw WorkEnvFileException("项目目录不可访问")) to stack.drop(1)
            TMP -> tmpDir to stack.drop(1)
            EXT -> (externalDir ?: File(rootfsDir, EXT)) to stack.drop(1)
            else -> rootfsDir to stack.toList()
        }
        return rest.fold(base) { acc, seg -> File(acc, seg) }
    }

    // 列目录：视图根额外保证 workspace/ 与 tmp/ 在场（即便磁盘上没有）
    override fun list(relPath: String, maxEntries: Int): List<WorkEnvFileEntry> {
        val real = resolve(relPath)
        val rawEntries = if (real.isDirectory) {
            real.listFiles()?.map { it.toViewEntry(relPath) }.orEmpty()
        } else {
            emptyList()
        }
        // ext 虚拟挂载点在场时，rootfs 里真实同名残留目录让位（resolve() 早已转发到外部根）
        val atRoot = relPath.trim('/').isEmpty()
        val entries = if (atRoot && externalDir != null) rawEntries.filter { it.relPath != EXT } else rawEntries
        // 视图根注入挂载点（磁盘上不存在）；注入后与真实条目统一排序（文件夹优先 → 名称升序）
        val injected = when {
            atRoot -> buildList {
                if (filesDir != null) add(WorkEnvFileEntry(name = WORKSPACE, relPath = WORKSPACE, isDirectory = true))
                add(WorkEnvFileEntry(name = TMP, relPath = TMP, isDirectory = true))
                if (externalDir != null) {
                    add(WorkEnvFileEntry(name = EXT, relPath = EXT, isDirectory = true))
                }
            }.filter { e -> entries.none { it.relPath == e.relPath } }
            else -> emptyList()
        }
        return (injected + entries)
            .sortedWith(compareByDescending<WorkEnvFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
            .take(maxEntries)
    }

    // 该路径是否是「转发挂载点」的根（workspace / tmp / ext 本身）——禁止删除以免误删数据根
    fun isMountRoot(relPath: String): Boolean =
        relPath.trim('/') in setOf(WORKSPACE, TMP, EXT)

    // 打开窗口化只读源（M1.5 大文件只读档）：整份不进内存，按行窗口读盘。
    // 编码按头部采样检测；建稀疏行索引需要流式扫一遍（纯字节，不 decode）。
    override fun openWindowed(relPath: String): com.mine.mio.core.model.text.WindowedTextSource {
        val file = resolve(relPath)
        if (!file.exists()) throw WorkEnvFileException("文件不存在: $relPath")
        if (!file.isFile) throw WorkEnvFileException("不是文件: $relPath")
        val encoding = file.inputStream().use { TextCodec.detect(TextCodec.sniffBytes(it)) }
        return FileWindowedTextSource(file, encoding.displayName)
    }

    // 读文本（超 maxBytes 头部截断）——直接读真实文件，不经 FileOps 的相对路径解析
    override fun readText(relPath: String, maxBytes: Int): com.mine.mio.core.model.WorkEnvFileText {
        val file = resolve(relPath)
        if (!file.exists()) throw WorkEnvFileException("文件不存在: $relPath")
        if (!file.isFile) throw WorkEnvFileException("不是文件: $relPath")
        val cap = (maxBytes.takeIf { it > 0 } ?: WorkEnvLimits.READ_MAX_BYTES).coerceAtMost(WorkEnvLimits.READ_MAX_BYTES)
        val total = file.length()
        // 二进制文件不当文本读（ELF 乱码会撑爆排版）；命中回 binary 标记，UI 走导出缓存 + 系统打开
        if (file.looksBinary()) {
            return com.mine.mio.core.model.WorkEnvFileText(
                text = "",
                truncated = false,
                totalBytes = total,
                binary = true,
            )
        }
        // 编码检测：先嗅头部采样再按上限分块读取解码——以前直接 UTF-8 硬读会把 GBK 文件读成乱码，
        // 用户一保存原文件就永久损毁。检测结果随结果回传，保存时按原编码写回。
        val encoding = file.inputStream().use { TextCodec.detect(TextCodec.sniffBytes(it)) }
        val head = file.inputStream().use { stream ->
            val out = ByteArrayOutputStream(minOf(cap, 16 * 1024))
            val chunk = ByteArray(16 * 1024)
            var remaining = cap
            while (remaining > 0) {
                val n = stream.read(chunk, 0, minOf(chunk.size, remaining))
                if (n <= 0) break
                out.write(chunk, 0, n)
                remaining -= n
            }
            out.toByteArray()
        }
        return com.mine.mio.core.model.WorkEnvFileText(
            text = TextCodec.decode(head, encoding),
            truncated = total > cap.toLong(),
            totalBytes = total,
            encoding = encoding.displayName,
        )
    }

    // 导入落位：目标目录 = 视图路径；同名自动 ` (1)` 后缀；返回实际落位的视图相对路径
    override fun importBytes(relDir: String, name: String, bytes: ByteArray): String {
        if (!LocalPathSecurity.isValidDirectoryEntryName(name)) {
            throw WorkEnvFileException("名称不可用: $name")
        }
        val safeName = name.trim()
        if (bytes.size.toLong() > WorkEnvLimits.IMPORT_MAX_BYTES) {
            throw WorkEnvFileException("导入文件超过 ${WorkEnvLimits.IMPORT_MAX_BYTES / (1024 * 1024)}MB 上限")
        }
        val dir = resolve(relDir).apply { mkdirs() }
        if (!dir.isDirectory) throw WorkEnvFileException("目标不是目录: $relDir")
        var target = File(dir, safeName)
        var index = 1
        while (target.exists()) {
            val stem = safeName.substringBeforeLast('.', safeName)
            val ext = safeName.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
            target = File(dir, "$stem (${index++})$ext")
        }
        target.writeBytes(bytes)
        return if (relDir.trim('/').isEmpty()) target.name else "${relDir.trim('/')}/${target.name}"
    }

    // 新建空文件或目录：目标目录 = 视图路径；名称拒绝空白/路径分隔符/`.`/`..`/非法字符/保留设备名，
    // 视图根层另拒挂载点同名（会被注入的 workspace/tmp/ext 遮蔽）；同名已存在 = 可读异常
    override fun createEntry(relDir: String, name: String, isDirectory: Boolean): String {
        if (!LocalPathSecurity.isValidDirectoryEntryName(name)) {
            throw WorkEnvFileException("名称不可用: $name")
        }
        val safe = name.trim()
        val relNorm = relDir.trim('/')
        if (relNorm.isEmpty() && safe in setOf(WORKSPACE, TMP, EXT)) {
            throw WorkEnvFileException("名称与挂载点同名: $safe")
        }
        val dir = resolve(relDir).apply { mkdirs() }
        if (!dir.isDirectory) throw WorkEnvFileException("目标不是目录: $relDir")
        val target = File(dir, safe)
        if (target.exists()) throw WorkEnvFileException("已存在同名条目: $safe")
        val created = if (isDirectory) target.mkdir() else target.createNewFile()
        if (!created) throw WorkEnvFileException("创建失败: $safe")
        return if (relNorm.isEmpty()) safe else "$relNorm/$safe"
    }

    // 写文本（编辑器保存通道）：临时文件 + 原子替换（与 FileOps.write 同款语义）。
    // 这里不能转调 FileOps.write(envDir, relPath)——本视图的 resolve 会把 /workspace、ext 等
    // 挂载点转发到真实目录，目标可能落在 envDir 之外，只能直接对已解析的 File 落盘。
    // encoding 必须传「读进来时检测到的那个」：按原编码写回，否则 GBK 文件会被存成 UTF-8 乱码。
    override fun writeText(
        relPath: String,
        content: String,
        encoding: TextEncoding,
    ) {
        val norm = relPath.trim('/')
        if (norm.isEmpty()) throw WorkEnvFileException("路径为空，不能写入")
        if (isMountRoot(relPath)) throw WorkEnvFileException("目标是挂载点，不能写为文件: $relPath")
        val target = resolve(norm)
        if (target.isDirectory) throw WorkEnvFileException("目标是目录，不能写为文件: $relPath")
        val bytes = TextCodec.encode(content, encoding)
        // 编辑器保存走独立上限（64MB 档），不能用 AI 写入的 2MB ——
        // 否则「能打开 10MB 文件、改一个字却存不进去」＝数据丢失。
        if (bytes.size.toLong() > WorkEnvLimits.EDITOR_WRITE_MAX_BYTES) {
            throw WorkEnvFileException(
                "内容过大：${bytes.size} 字节，超过编辑器上限 ${WorkEnvLimits.EDITOR_WRITE_MAX_BYTES} 字节",
            )
        }
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp-${System.nanoTime()}")
        try {
            temp.writeBytes(bytes)
            java.nio.file.Files.move(
                temp.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (e: Exception) {
            temp.delete()
            throw WorkEnvFileException("写入失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // 删除（文件或目录递归且不跟随符号链接/目录联接）；挂载点根（workspace/tmp/ext）一律拒绝，返回 0
    override fun delete(relPath: String): Int {
        if (relPath.trim('/').isEmpty() || isMountRoot(relPath)) return 0
        val target = resolve(relPath)
        val targetPath = target.toPath()
        if (!java.nio.file.Files.exists(targetPath, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return 0
        if (FileOps.isSymlinkOrReparsePoint(targetPath) || !target.isDirectory) {
            if (!java.nio.file.Files.deleteIfExists(targetPath)) {
                throw WorkEnvFileException("删除失败: $relPath")
            }
            return 1
        }
        return FileOps.deleteTreeNoFollow(target)
    }

    // 是否二进制：读头若干字节，出现 NUL 即判二进制；纯文本绝无 NUL，空文件按文本处理
    private fun File.looksBinary(): Boolean {
        if (length() <= 0L) return false
        val buf = ByteArray(BINARY_SNIFF_BYTES)
        val n = runCatching { inputStream().use { it.read(buf) } }.getOrDefault(0)
        for (i in 0 until n) if (buf[i] == 0.toByte()) return true
        return false
    }

    // 把文件内容原样复制到 dest（供二进制文件导出缓存后交系统打开）；返回 true = 复制成功
    override fun exportTo(relPath: String, dest: File): Boolean {
        val file = resolve(relPath)
        if (!file.exists() || !file.isFile) return false
        return runCatching {
            dest.parentFile?.mkdirs()
            file.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
            true
        }.getOrDefault(false)
    }

    private fun File.toViewEntry(parentRel: String): WorkEnvFileEntry {
        val rel = if (parentRel.isEmpty()) name else "${parentRel.trim('/')}/$name"
        return WorkEnvFileEntry(
            name = name,
            relPath = rel,
            isDirectory = isDirectory,
            sizeBytes = if (isFile) length() else 0L,
        )
    }
}
