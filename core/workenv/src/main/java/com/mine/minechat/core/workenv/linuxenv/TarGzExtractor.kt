package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.workenv.filecore.PathGuard
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Paths

/**
 * `.tar.gz` → 目录树物化器（M2-D7 手写解压器，M2方案 §3.3）：GZIPInputStream + [TarReader]。
 *
 * 安检三闸（红队口径照 M1 PathGuard 纪律）：
 * - [normalizeTarPath] 拒 `..` 段与绝对路径条目（抛 [TarExtractException]）；
 * - safeResolve canonical 前缀校验（复用 [PathGuard.isInside]，防兄弟前缀欺骗）；
 * - symlink 目标 canonical 后必须仍在根内（解链防「先建跳板再逃逸」），逃逸 = 拒收；
 *   **绝对目标按 chroot 语义以根树重解读并相对化落链**——2026-10-05 真镜像实锤：Alpine
 *   306/335 条 symlink 是 `bin/sh → /bin/busybox` 绝对形，一刀切跳过会吃空 bin/ ⇒ Doctor
 *   永判「bin/sh 缺失」；相对化后宿主侧 isFile 可穿链（Doctor 判据）、chroot 内语义等价、树自包含。
 *
 * 其余降级口径：hardlink 建链失败降级复制、源缺失跳过；FIFO/字符/块设备跳过（proot 侧重建）；
 * mode → setRWX（owner 三位）、mtime → setLastModified。协作取消 = [isActive] 每条目一拍。
 */
object TarGzExtractor {

    /**
     * 解压 [tarGz] 到 [destRoot]（不存在则创建）；返回实际落地条目数。
     * [onEntry] 每落地一条回调一次（累计数，供 Extracting 进度）；[isActive] false = 抛 [CancellationException]。
     */
    fun extract(
        tarGz: File,
        destRoot: File,
        onEntry: (Int) -> Unit = {},
        isActive: () -> Boolean = { true },
    ): Int {
        destRoot.mkdirs()
        val rootCanon = destRoot.canonicalFile
        var count = 0
        tarGz.inputStream().buffered().use { raw ->
            java.util.zip.GZIPInputStream(raw).use { gz ->
                val reader = TarReader(gz)
                while (true) {
                    if (!isActive()) throw CancellationException("rootfs 解压已取消")
                    val entry = reader.nextEntry() ?: break
                    if (materialize(rootCanon, entry, reader)) {
                        count++
                        onEntry(count)
                    }
                }
            }
        }
        return count
    }

    /** @return true = 实际落地；false = 正当跳过（根标记/设备条目/hardlink 源缺失）。 */
    private fun materialize(rootCanon: File, entry: TarEntry, reader: TarReader): Boolean {
        val rel = normalizeTarPath(entry.name) ?: return false // "./" 根标记
        val target = safeResolve(rootCanon, rel)
        when (entry.type) {
            '5' -> {
                target.mkdirs()
                applyMode(target, entry.mode)
                applyMtime(target, entry)
            }
            '0' -> {
                if (target.isDirectory) throw TarExtractException("tar 条目冲突（目录位写文件）: $rel")
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { reader.readData(it) }
                applyMode(target, entry.mode)
                applyMtime(target, entry)
            }
            '2' -> return materializeSymlink(rootCanon, rel, target, entry)
            '1' -> return materializeHardlink(rootCanon, target, entry)
            else -> return false // FIFO/字符/块设备：JVM 造不了，proot bind /dev 时重建
        }
        return true
    }

    private fun materializeSymlink(rootCanon: File, rel: String, target: File, entry: TarEntry): Boolean {
        val link = entry.linkName.trim()
        if (link.isEmpty()) throw TarExtractException("symlink 目标为空: $rel")
        // 绝对目标一律按根重锚（chroot 语义 /x ≡ 根内 x）：Alpine 真镜像 306/335 条 symlink
        // 都是 /bin/busybox 类绝对形，一刀切跳过会吃空 bin/（2026-10-05 真机「永判损坏」根因）。
        val relative = !link.startsWith("/")
        val parent = target.parentFile ?: rootCanon
        val resolved = if (relative) {
            File(parent, link).canonicalFile
        } else {
            File(rootCanon, link.removePrefix("/")).canonicalFile
        }
        if (!PathGuard.isInside(rootCanon, resolved)) {
            throw TarExtractException("symlink 目标逃逸根目录: $rel -> $link")
        }
        // 链文本一律相对化：宿主侧 isFile 可穿链（Doctor bin/sh 判据），chroot 内语义不变
        val linkText = if (relative) {
            link
        } else {
            parent.toPath().relativize(resolved.toPath()).toString().replace('\\', '/')
        }
        try {
            Files.deleteIfExists(target.toPath())
            parent.mkdirs()
            Files.createSymbolicLink(target.toPath(), Paths.get(linkText))
        } catch (e: Exception) {
            throw TarExtractException("symlink 创建失败: $rel（${e.message ?: e.javaClass.simpleName}）")
        }
        return true
    }

    private fun materializeHardlink(rootCanon: File, target: File, entry: TarEntry): Boolean {
        val rel = normalizeTarPath(entry.linkName)
            ?: throw TarExtractException("hardlink 目标非法: ${entry.name} -> ${entry.linkName}")
        val source = safeResolve(rootCanon, rel)
        if (!source.isFile) return false // 源缺失（tar 序异常）：跳过非致命
        target.parentFile?.mkdirs()
        return try {
            Files.deleteIfExists(target.toPath())
            Files.createLink(target.toPath(), source.toPath())
            true
        } catch (e: Exception) {
            try { // 降级复制（跨设备/文件系统不支持硬链）
                source.copyTo(target, overwrite = true)
                true
            } catch (e2: Exception) {
                throw TarExtractException("hardlink 落地失败: ${entry.name}（${e2.message ?: e2.javaClass.simpleName}）")
            }
        }
    }

    /**
     * tar 路径归一：`\`→`/`、掐头尾空白、剥 `./` 前缀段；空/`.` = null（根标记，跳过）；
     * 绝对路径与任何 `..` 段 = 抛 [TarExtractException]（拒收，不是跳过——红队口径）。
     */
    fun normalizeTarPath(raw: String): String? {
        val path = raw.trim().replace('\\', '/')
        if (path.isEmpty()) return null
        if (path.startsWith("/")) throw TarExtractException("tar 禁止绝对路径条目: $path")
        val segments = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." }) throw TarExtractException("tar 条目试图以 .. 逃逸: $path")
        if (segments.isEmpty()) return null
        return segments.joinToString("/")
    }

    /** 归一路径 → 根内真实文件（canonical 前缀校验，越界抛可读异常）。 */
    private fun safeResolve(rootCanon: File, rel: String): File {
        val target = File(rootCanon, rel).canonicalFile
        if (!PathGuard.isInside(rootCanon, target)) {
            throw TarExtractException("tar 条目越界: $rel")
        }
        return target
    }

    /** mode 八进制 → owner rwx 三位（Android 单 UID 语境，owner 位即生效位）。 */
    private fun applyMode(target: File, mode: Int) {
        if (mode <= 0) return
        target.setReadable(mode and 0x100 != 0)
        target.setWritable(mode and 0x80 != 0)
        target.setExecutable(mode and 0x40 != 0)
    }

    private fun applyMtime(target: File, entry: TarEntry) {
        if (entry.mtimeSeconds > 0) target.setLastModified(entry.mtimeSeconds * 1000)
    }
}
