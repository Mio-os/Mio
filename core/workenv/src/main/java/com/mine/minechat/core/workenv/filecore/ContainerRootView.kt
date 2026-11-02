package com.mine.minechat.core.workenv.filecore

import com.mine.minechat.core.model.WorkEnvFileEntry
import java.io.File

/**
 * 容器根视图（M4 · UI 全权限视野）：把「容器里看到的世界」映射回宿主真实文件。
 *
 * **视图 = 用户/AI 在容器里看到的那个 `/`**：
 * ```
 * /                    → envs/<envId>/rootfs/      （真实磁盘树）
 * ├── bin/ usr/ etc/    → 真实系统文件
 * ├── workspace/        → envs/<envId>/files/       ★挂载点转发（真实数据）
 * └── tmp/              → envs/<envId>/tmp/         ★挂载点转发
 * ```
 * 关键：**`/workspace` 与 `/tmp` 在 rootfs 磁盘上并不存在**（它们是 proot `-b` 注入的），
 * 所以浏览这两个前缀时必须转发到真实目录——否则用户看到的是空。
 *
 * **零防范（2026-10-29 用户令）**：本视图给的是**完整 Linux 权限**——`/bin` `/usr` 也能读能写能删，
 * 不做系统目录只读、不做二次确认。人删自己的东西是人的自由；删坏了重装容器即可。
 * `..` 上跳允许到视图根为止（不越出 env 目录），这是「不给 app 私有数据」的技术边界，
 * **不是对人的防范**——再往上就是聊天数据库与 API key，那是另一个进程的领地。
 */
private const val BINARY_SNIFF_BYTES = 8192

internal class ContainerRootView(
    private val envDir: File,
    private val rootfsDir: File = File(envDir, "rootfs"),
    private val filesDir: File = File(envDir, "files"),
    private val tmpDir: File = File(envDir, "tmp"),
    /** M7：外部根（全局公共存储 / 子集）；null = 未开启。 */
    private val externalDir: File? = null,
) {

    companion object {
        /** 容器内挂载点（与 ProotCommand.WORKSPACE_DIR / TMP_DIR 保持一致）。 */
        const val WORKSPACE = "workspace"
        const val TMP = "tmp"
        /** M7 外部根虚拟挂载点（UI 与 AI 的 ext/ 前缀一致）。 */
        const val EXT = "ext"
    }

    /**
     * 视图相对路径 → 宿主真实 [File]（**不校验、不拒绝**：UI 全权限）。
     * `relPath` 为空 = 视图根 `/`。
     */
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
            WORKSPACE -> filesDir to stack.drop(1)
            TMP -> tmpDir to stack.drop(1)
            EXT -> (externalDir ?: File(rootfsDir, EXT)) to stack.drop(1)
            else -> rootfsDir to stack.toList()
        }
        return rest.fold(base) { acc, seg -> File(acc, seg) }
    }

    /** 视图相对路径的父路径（根 = ""，根的父 = null；ext 与 workspace 平级，父 = 根）。 */
    fun parentOf(relPath: String): String? {
        val norm = relPath.replace('\\', '/').trim('/')
        if (norm.isEmpty()) return null
        val idx = norm.lastIndexOf('/')
        return if (idx < 0) "" else norm.substring(0, idx)
    }

    /**
     * 列目录：[relPath] 是视图路径，条目名按视图语义给——
     * 视图根额外保证 `workspace/` 与 `tmp/` 在场（即便 rootfs 磁盘上没有）。
     */
    fun list(relPath: String, maxEntries: Int): List<WorkEnvFileEntry> {
        val real = resolve(relPath)
        val rawEntries = if (real.isDirectory) {
            real.listFiles()?.map { it.toViewEntry(relPath) }.orEmpty()
        } else {
            emptyList()
        }
        // M7：ext 虚拟挂载点在场时，rootfs 里真实同名残留目录一律让位——
        // resolve() 早已把 ext/ 转发到外部根，真实目录永远走不到；留着只会挤掉注入的「外部目录」名。
        val atRoot = relPath.trim('/').isEmpty()
        val entries = if (atRoot && externalDir != null) rawEntries.filter { it.relPath != EXT } else rawEntries
        // 视图根注入两个挂载点（真实磁盘上不存在）；注入后与真实条目统一排序（用户裁定 2026-11-02：
        // 不置顶——文件夹优先 → 名称小写升序，英文天然在前、中文殿后；显示名 = 路径段，不另起名）
        val injected = when {
            atRoot -> buildList {
                add(WorkEnvFileEntry(name = WORKSPACE, relPath = WORKSPACE, isDirectory = true))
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

    /** 该路径是否是「转发挂载点」的根（workspace / tmp / ext 本身）——禁止删除以免误删数据根。 */
    fun isMountRoot(relPath: String): Boolean =
        relPath.trim('/') in setOf(WORKSPACE, TMP, EXT)

    /** 读文本（超 [maxBytes] 头部截断）——直接读真实文件，不经 FileOps 的相对路径解析。 */
    fun readText(relPath: String, maxBytes: Int): com.mine.minechat.core.model.WorkEnvFileText {
        val file = resolve(relPath)
        if (!file.exists()) throw WorkEnvFileException("文件不存在: $relPath")
        if (!file.isFile) throw WorkEnvFileException("不是文件: $relPath")
        val total = file.length()
        // 二进制文件**不当文本读**：旧实现把 ELF 读成超长乱码塞进单个 Text，主线程排版爆算 ⇒ 卡死闪退
        // （2026-10-30 用户报障 bin/arch）。命中即回 binary 标记，UI 改走「导出缓存 + 系统打开」。
        if (file.looksBinary()) {
            return com.mine.minechat.core.model.WorkEnvFileText(
                text = "",
                truncated = false,
                totalBytes = total,
                binary = true,
            )
        }
        if (total <= maxBytes) {
            return com.mine.minechat.core.model.WorkEnvFileText(
                text = file.readText(),
                truncated = false,
                totalBytes = total,
            )
        }
        val head = file.inputStream().use { stream ->
            val buf = ByteArray(maxBytes)
            var read = 0
            while (read < maxBytes) {
                val n = stream.read(buf, read, maxBytes - read)
                if (n <= 0) break
                read += n
            }
            buf.copyOf(read)
        }
        return com.mine.minechat.core.model.WorkEnvFileText(
            text = String(head, Charsets.UTF_8),
            truncated = true,
            totalBytes = total,
        )
    }

    /**
     * 导入落位（用户侧 20MB 尺子）：目标目录 = [relDir]（视图路径）；同名自动 ` (1)` 后缀。
     * @return 实际落位的视图相对路径。
     */
    fun importBytes(relDir: String, name: String, bytes: ByteArray): String {
        if (bytes.size.toLong() > WorkEnvLimits.IMPORT_MAX_BYTES) {
            throw WorkEnvFileException("导入文件超过 ${WorkEnvLimits.IMPORT_MAX_BYTES / (1024 * 1024)}MB 上限")
        }
        val dir = resolve(relDir).apply { mkdirs() }
        if (!dir.isDirectory) throw WorkEnvFileException("目标不是目录: $relDir")
        var target = File(dir, name)
        var index = 1
        while (target.exists()) {
            val stem = name.substringBeforeLast('.', name)
            val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
            target = File(dir, "$stem (${index++})$ext")
        }
        target.writeBytes(bytes)
        return if (relDir.trim('/').isEmpty()) target.name else "${relDir.trim('/')}/${target.name}"
    }

    /** 删除（文件或目录递归）；挂载点根（workspace/tmp/ext）一律拒绝，返回 0。 */
    fun delete(relPath: String): Int {
        if (relPath.trim('/').isEmpty() || isMountRoot(relPath)) return 0
        val target = resolve(relPath)
        if (!target.exists()) return 0
        val count = walkCount(target)
        if (!target.deleteRecursively()) throw WorkEnvFileException("删除失败: $relPath")
        return count
    }

    private fun walkCount(file: File): Int =
        if (file.isDirectory) 1 + (file.listFiles()?.sumOf { walkCount(it) } ?: 0) else 1

    /**
     * 是否二进制：读头 [BINARY_SNIFF_BYTES] 字节，**出现 NUL 即判二进制**。
     * ELF（`\x7fELF` 后紧跟 `\0\0\0\0`）/ 图片 / 压缩包 / apk 全在首页命中；纯文本（含 UTF-8 中文、
     * CRLF）绝无 NUL ⇒ 不会误判。空文件按文本处理。
     */
    private fun File.looksBinary(): Boolean {
        if (length() <= 0L) return false
        val buf = ByteArray(BINARY_SNIFF_BYTES)
        val n = runCatching { inputStream().use { it.read(buf) } }.getOrDefault(0)
        for (i in 0 until n) if (buf[i] == 0.toByte()) return true
        return false
    }

    /**
     * 把文件内容**原样复制**到 [dest]（供二进制文件导出缓存后交系统打开，不经过任何文本解码）。
     * 返回 true = 复制成功。
     */
    fun exportTo(relPath: String, dest: File): Boolean {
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
