package com.mine.minechat.feature.workenv

import androidx.annotation.StringRes
import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvStats

/** 文件预览弹层数据（readText 结果 + 文件名）。 */
data class WorkEnvPreview(
    val fileName: String,
    val text: String,
    val truncated: Boolean = false,
    val totalBytes: Long = 0L,
)

/** 工作环境详情页 UI 状态（文件 / 设置两页签共用一份）。 */
data class WorkEnvDetailUiState(
    val envId: String = "",
    val name: String = "",
    val tab: Int = 0,
    /** 当前浏览目录（相对工作区根、`/` 分隔；"" = 根目录）。 */
    val currentPath: String = "",
    val entries: List<WorkEnvFileEntry> = emptyList(),
    val stats: WorkEnvStats = WorkEnvStats(0, 0L),
    val capability: WorkEnvCapability? = null,
    val createdAt: Long = 0L,
    val preview: WorkEnvPreview? = null,
    val deleteFileTarget: WorkEnvFileEntry? = null,
    val showDeleteEnvDialog: Boolean = false,
    /** 绑定容器 id（meta.rootfsId，'' = 跟随默认容器，M3-D6）。 */
    val rootfsId: String = "",
    /** 容器登记表投影（绑定选择器候选；能力档案行不受影响 = 默认容器摘要）。 */
    val containers: List<ContainerState> = emptyList(),
    val showBindDialog: Boolean = false,
    /** 一次性失败提示的文案资源（Screen 弹一次后 [WorkEnvDetailViewModel.onErrorShown] 清位；null = 无提示）。 */
    @StringRes val errorText: Int? = null,
) {
    /** 面包屑段（currentPath 按 `/` 拆；空 = 根目录只有「工作区」一段）。 */
    val breadcrumb: List<String>
        get() = if (currentPath.isEmpty()) emptyList() else currentPath.split("/")

    /** 绑定容器显示名：null = 跟随默认；登记表查无此 id = 绑定悬空（SettingsTab 标红提示重绑）。 */
    val rootfsBindName: String?
        get() {
            val match = containers.firstOrNull { it.info.imageId == rootfsId } ?: return null
            return match.info.displayName
        }

    /** 绑定悬空（指向的容器已删除登记）。 */
    val rootfsBindMissing: Boolean
        get() = rootfsId.isNotEmpty() && containers.none { it.info.imageId == rootfsId }
}
