package com.mine.minechat.core.model

/**
 * 工作区读取上限（字节）：domain 接口默认参数与 core:workenv 引擎共用的唯一权威值。
 * 超限截断返回（[WorkEnvFileText.truncated] = true），不报错不拒绝。
 * 其余限额（写 2M / 列表 500 / 搜索 100 / 导入 20M …）住 `core:workenv` 的 `WorkEnvLimits.kt`；
 * 本常量之所以住 model，是因为 domain 接口签名要给默认值而 domain 不能依赖 workenv。
 */
const val WORKENV_READ_MAX_BYTES: Int = 512 * 1024

/**
 * 工作环境（WorkEnv · 里程碑一文件面）：app 私有区的一棵目录树，助手经 [Assistant.workenvId]
 * 软引用绑定（酒馆式，对齐 [KnowledgeBase] 先例）；AI 经八件套 `workenv_*` 显式工具读写其中文件，
 * 零隐式注入 prompt 管线。
 *
 * 存储 = 文件系统即真相（`filesDir/workenv/envs/<id>/{meta.json, files/}`，无 Room 桶）：
 * 本类是 meta.json 的 domain 投影；`files/` 子树 = 工具可达根，meta.json 天然在工具范围之外。
 * 设计档案 → `design/功能/workenv/方案.md`。
 */
data class WorkEnv(
    val id: String,
    val name: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/**
 * 工作区内一个文件/目录条目（列表与搜索结果共用）。
 * [relPath] 一律相对工作区根（`files/` 子树）、`/` 分隔，是工具与 UI 的统一寻址方式。
 */
data class WorkEnvFileEntry(
    val name: String,
    val relPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val lastModified: Long = 0L,
)

/** 工作区体量快照（详情页「基本信息」与列表页副标题用）。 */
data class WorkEnvStats(
    val fileCount: Int,
    val totalBytes: Long,
)

/**
 * 文本读取结果：超过 [WORKENV_READ_MAX_BYTES] 时头部截断，
 * [truncated] = true 且 [totalBytes] 报全量字节数（工具据此提示剩余量）。
 */
data class WorkEnvFileText(
    val text: String,
    val truncated: Boolean = false,
    val totalBytes: Long = 0L,
    /**
     * 二进制文件（ELF/图片/压缩包…）：**文本面为空、不可当文本渲染**。
     * 2026-10-30 用户报障「点进 bin/arch 卡死闪退」——旧实现把 ELF 当 UTF-8 读成超长乱码串
     * 再塞进单个 `Text`，主线程排版爆算 ⇒ ANR/OOM、无 Java 栈。
     * 现在命中即 `binary = true`，UI 改走「导出到缓存 + ACTION_VIEW 交系统打开」（对齐 rikkahub）。
     */
    val binary: Boolean = false,
)

/**
 * 设备能力档案（详情页「能力档案」区展示；由 core:workenv 的 CapabilityProbe 真 exec 探测，
 * 惰性一次 + 内存缓存）。false 项不报错——搜索引擎自动走 Kotlin 回退，M2 项灰显。
 * [detail] = 人读摘要（版本号/缺失原因），可空。
 * [proot] / [rootfsStatus] = M2 两字段（默认值追加，M1 消费方零改动，M2方案 §3.6）：
 * proot = 两件套在场且真 exec `--version` 过；rootfsStatus = 镜像状态人读摘要
 * （「已装〈镜像名〉」/「未安装」/「损坏」，[LinuxEnvStatus] 的展示投影）。
 */
data class WorkEnvCapability(
    val abi: String,
    val ripgrep: Boolean,
    val busybox: Boolean,
    val jq: Boolean,
    val toybox: Boolean,
    val detail: String = "",
    val proot: Boolean = false,
    val rootfsStatus: String = "",
)
