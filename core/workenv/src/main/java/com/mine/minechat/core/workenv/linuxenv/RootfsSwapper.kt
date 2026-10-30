package com.mine.minechat.core.workenv.linuxenv

import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * 容器换位器（自 [RootfsInstaller] 拆出守 300 行门）：**树 + meta 一起原子换位**。
 *
 * 两者同级（`rootfs/` 与 `rootfs.meta.json`），不能只换一半——单换树会出现「新树配旧 meta」
 * 的数据不一致。步骤：旧树/旧 meta 先挪 `.old-*` → 新树、新 meta 依次 move
 * → 任一步失败则双双回滚 → 成功后删旧。
 *
 * 换位顺序 = **先树后 meta**：树到位而 meta 失败 ⇒ Doctor 判 Broken（可重装提示），
 * 不会静默留下可用但元数据错误的容器。
 */
internal object RootfsSwapper {

    fun swap(staging: File, stagingMeta: File, rootfsDir: File) {
        rootfsDir.parentFile?.mkdirs()
        val envDir = rootfsDir.parentFile
        var oldTree: File? = null
        var oldMeta: File? = null
        if (rootfsDir.exists()) {
            oldTree = File(envDir, "${rootfsDir.name}.old-${System.nanoTime()}")
            if (!rootfsDir.renameTo(oldTree)) throw IOException("旧容器目录挪位失败")
        }
        val metaFile = RootfsDoctor.envMetaFile(envDir)
        if (metaFile.exists()) {
            oldMeta = File(envDir, "${metaFile.name}.old-${System.nanoTime()}")
            if (!metaFile.renameTo(oldMeta)) {
                oldTree?.renameTo(rootfsDir)
                throw IOException("旧容器 meta 挪位失败")
            }
        }
        try {
            Files.move(staging.toPath(), rootfsDir.toPath())
            Files.move(stagingMeta.toPath(), metaFile.toPath())
        } catch (e: Exception) {
            // 回滚：新树挪走、旧树与旧 meta 复位
            rootfsDir.deleteRecursively()
            val rollbackTree = oldTree
            if (rollbackTree != null && !rollbackTree.renameTo(rootfsDir)) {
                throw IOException("换位失败且旧树回滚失败：${e.message ?: e.javaClass.simpleName}", e)
            }
            val rollbackMeta = oldMeta
            if (rollbackMeta != null && !rollbackMeta.renameTo(metaFile)) {
                throw IOException("换位失败且旧 meta 回滚失败：${e.message ?: e.javaClass.simpleName}", e)
            }
            throw e
        }
        oldTree?.deleteRecursively()
        oldMeta?.delete()
    }
}
