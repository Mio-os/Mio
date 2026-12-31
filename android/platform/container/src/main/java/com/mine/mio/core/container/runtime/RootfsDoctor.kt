package com.mine.mio.core.container.runtime

import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.container.filecore.FileOps
import java.io.File
import java.io.IOException
import java.nio.file.Files

// rootfs 落盘状态判定器：已装 = meta 在 + rootfs/bin/sh isFile，缺腿 = Broken（提示重装）；
// 只判静态三态，Downloading/Extracting 由 RootfsInstaller 驱动。rootfs/ 直接就是容器根
//（proot -r 指向它），meta 为同级兄弟文件。
object RootfsDoctor {

    // 工作区内容器目录名（= 容器根，直接给 proot -r）
    const val ROOTFS_DIR_NAME = "rootfs"

    // 容器元数据文件名（与 rootfs/ 同级——放进去会污染容器 /）
    const val META_FILE_NAME = "rootfs.meta.json"

    // 容器根：containers/<id>/rootfs/（proot -r 指向它）
    fun envRootfsDir(envDir: File) = File(envDir, ROOTFS_DIR_NAME)

    // 容器根（语义别名，与 envRootfsDir 同物）
    fun envRootTree(envDir: File) = envRootfsDir(envDir)

    // 容器元数据文件：containers/<id>/rootfs.meta.json
    fun envMetaFile(envDir: File) = File(envDir, META_FILE_NAME)

    // 判定该工作区容器的落盘状态（无 rootfs 目录 = NotInstalled）
    fun check(envDir: File): ContainerRuntimeStatus {
        val dir = envRootfsDir(envDir)
        if (!dir.isDirectory) return ContainerRuntimeStatus.NotInstalled
        val meta = RootfsMetaIo.read(envMetaFile(envDir))
            ?: return ContainerRuntimeStatus.Broken("容器 meta 缺失或损坏，请重装")
        if (!File(dir, "bin/sh").isFile) {
            return ContainerRuntimeStatus.Broken("rootfs 不完整（bin/sh 缺失），请重装")
        }
        return ContainerRuntimeStatus.Installed(RootfsMetaIo.toImageInfo(meta))
    }
}

// 安装镜像规格解析（纯函数）：url 非空 = 自定义直链 spec；空 = 内置官方条目（按本机 ABI）。
// 自定义条目 displayName 由链接尾段推导，空则「自定义容器」。
internal object RootfsSpecResolver {

    fun resolve(
        url: String,
        androidAbi: String,
        specFor: (String) -> RootfsImageSpec?,
    ): RootfsImageSpec? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return specFor(androidAbi)
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return null
        val name = trimmed.substringAfterLast('/').substringBefore('?')
            .removeSuffix(".tar.gz").removeSuffix(".tgz").trim()
        return RootfsImageSpec(
            imageId = "custom-${System.currentTimeMillis()}",
            displayName = name.ifEmpty { "自定义容器" },
            version = "自定义",
            abi = RootfsRegistry.linuxAbi(androidAbi),
            urls = listOf(trimmed),
            sha256 = "",
            sizeBytes = 0L,
        )
    }
}

// 容器换位器：树 + meta 一起原子换位（旧件挪 .old-* → 新件 move → 失败双双回滚 → 成功删旧）。
// 顺序 = 先树后 meta：树到位而 meta 失败 ⇒ Doctor 判 Broken，不会静默留下元数据错误的容器。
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
            FileOps.deleteTreeNoFollow(rootfsDir)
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
        oldTree?.let { FileOps.deleteTreeNoFollow(it) }
        oldMeta?.delete()
    }
}
