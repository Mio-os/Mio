package com.mine.minechat.core.workenv.linuxenv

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
