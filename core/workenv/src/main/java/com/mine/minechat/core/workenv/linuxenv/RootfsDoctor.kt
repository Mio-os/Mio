package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import java.io.File

/**
 * rootfs 落盘状态判定器（M4 · 容器归工作区）：
 * **已装 = meta 在 + `rootfs/bin/sh` isFile**；任何缺腿 = Broken（UI 提示重装）。
 * 只判静态三态（NotInstalled / Installed / Broken）；Downloading/Extracting 两动态态由
 * [RootfsInstaller] 在安装流程中驱动。
 *
 * **1:1 口径（2026-10-29 用户裁定）**：容器住工作区自己目录内，**`rootfs/` 直接就是容器根**
 * （proot `-r` 指向它）——`envs/<id>/rootfs/{bin,usr,etc,…}`；
 * 元数据 = **同级兄弟文件** `envs/<id>/rootfs.meta.json`（不进容器根，故 `ls /` 干净）。
 * 删工作区即随目录递归删除 ⇒ 同生共死，不存在跨工作区共享。
 */
object RootfsDoctor {

    /** 工作区内容器目录名（= 容器根，直接给 proot `-r`）。 */
    const val ROOTFS_DIR_NAME = "rootfs"

    /** 容器元数据文件名（与 [`rootfs/`] **同级**——放进去会污染容器 `/`）。 */
    const val META_FILE_NAME = "rootfs.meta.json"

    /** 工作区的容器根：`envs/<envId>/rootfs/`（proot `-r` 指向它）。 */
    fun envRootfsDir(envDir: File) = File(envDir, ROOTFS_DIR_NAME)

    /** 容器根（语义别名，与 [envRootfsDir] 同物——旧调用点仍读作「根树」）。 */
    fun envRootTree(envDir: File) = envRootfsDir(envDir)

    /** 容器元数据文件：`envs/<envId>/rootfs.meta.json`。 */
    fun envMetaFile(envDir: File) = File(envDir, META_FILE_NAME)

    /** 判定该工作区容器的落盘状态（无 rootfs 目录 = NotInstalled）。 */
    fun check(envDir: File): LinuxEnvStatus {
        val dir = envRootfsDir(envDir)
        if (!dir.isDirectory) return LinuxEnvStatus.NotInstalled
        val meta = RootfsMetaIo.read(envMetaFile(envDir))
            ?: return LinuxEnvStatus.Broken("容器 meta 缺失或损坏，请重装")
        if (!File(dir, "bin/sh").isFile) {
            return LinuxEnvStatus.Broken("rootfs 不完整（bin/sh 缺失），请重装")
        }
        return LinuxEnvStatus.Installed(RootfsMetaIo.toImageInfo(meta))
    }
}
