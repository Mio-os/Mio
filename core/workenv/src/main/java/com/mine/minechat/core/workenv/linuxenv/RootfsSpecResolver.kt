package com.mine.minechat.core.workenv.linuxenv

/**
 * 安装镜像规格解析（M4 · 容器归工作区，允许**自定义链接**）：
 * - [url] 非空 ⇒ 自定义 spec（单源直链、sha256 不校验、总量未知 ⇒ 不定量进度）；
 * - [url] 空 ⇒ 走 [specFor] 拿内置官方条目（按本机 ABI；未适配 = null）。
 * 自定义条目 displayName 由链接尾段推导（去 .tar.gz/.tgz），空则「自定义容器」。
 * 纯函数（无 IO / 无状态），JVM 可直接钉形——自 [RootfsInstaller] 拆出守 300 行硬门。
 */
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
