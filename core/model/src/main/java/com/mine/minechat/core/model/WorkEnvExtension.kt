package com.mine.minechat.core.model

/**
 * 工作区拓展配置（M6，**只落工作区自己的 meta.json**，不进主库）。
 *
 * - [global]：用户是否启用「全文件访问」。真实系统权限由
 *   `MANAGE_EXTERNAL_STORAGE`（API 30+）/ `READ|WRITE_EXTERNAL_STORAGE`（API 26–29）决定；
 *   本字段只记「用户想用」，调用前必须再查系统授权，撤销即降级。
 * - [nativeShell]：是否启用原生 Android shell（危险模式）。**仅在 [global] 且 [path] 为空时有效**——
 *   原生 shell 没有目录围栏，选了子集就必须禁用。
 * - [treeUri]：SAF 目录授权（`content://...`，持久化）。
 * - [path]：由 treeUri 解析出的真实路径（子集根）；空 = 不限定（全局）或未启用。
 *
 * 语义：`path` 非空 ⇒ AI 的工作根 = 该目录（只能在这棵树里工作）；
 * 否则 `global` ⇒ 工作根 = 共享存储根；两者都无 ⇒ 工作根 = 工作区 `files/`（现状）。
 */
data class WorkEnvExtension(
    val global: Boolean = false,
    val nativeShell: Boolean = false,
    val treeUri: String = "",
    val path: String = "",
) {
    /** 是否处于拓展生效态（有子集或全局）。 */
    val enabled: Boolean get() = global || path.isNotBlank()
}
