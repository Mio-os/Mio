package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import java.io.File

/**
 * rootfs 落盘状态判定器（M2方案 §3.3，MR 同款判据）：
 * **已装 = meta 在 + imageId 匹配当前注册表 spec + `root/bin/sh` isFile**；任何缺腿 = Broken（UI 提示重装）。
 * 只判静态三态（NotInstalled / Installed / Broken）；Downloading/Extracting 两动态态由
 * [RootfsInstaller] 在安装流程中驱动。注册表升级出旧 imageId 残留树 = 视同未安装
 * （新 imageId 重新下载，旧树占盘至 uninstall 全清——知情项）。
 */
object RootfsDoctor {

    /** 镜像注册区根：`workenv/rootfs/`。 */
    fun rootfsDir(baseDir: File) = File(baseDir, "rootfs")

    /** 单镜像目录：`workenv/rootfs/<imageId>/`。 */
    fun imageDir(baseDir: File, imageId: String) = File(rootfsDir(baseDir), imageId)

    /** 镜像根树（proot `-r` 指向）：`workenv/rootfs/<imageId>/root/`。 */
    fun rootTree(baseDir: File, imageId: String) = File(imageDir(baseDir, imageId), RootfsMetaIo.ROOT_DIR_NAME)

    /** @param spec 本机 ABI 对应注册条目；null（无注册镜像）= Broken。 */
    fun check(baseDir: File, spec: RootfsImageSpec?, abi: String): LinuxEnvStatus {
        if (spec == null) return LinuxEnvStatus.Broken("本机 ABI（$abi）暂无注册 rootfs 镜像")
        val dir = imageDir(baseDir, spec.imageId)
        if (!dir.isDirectory) return LinuxEnvStatus.NotInstalled
        val meta = RootfsMetaIo.read(File(dir, RootfsMetaIo.META_FILE_NAME))
            ?: return LinuxEnvStatus.Broken("镜像 meta 缺失或损坏，请重装")
        if (meta.imageId != spec.imageId) return LinuxEnvStatus.Broken("镜像 meta 与注册表失配，请重装")
        if (!File(rootTree(baseDir, spec.imageId), "bin/sh").isFile) {
            return LinuxEnvStatus.Broken("rootfs 不完整（bin/sh 缺失），请重装")
        }
        return LinuxEnvStatus.Installed(RootfsMetaIo.toImageInfo(meta, spec))
    }
}
