package com.mine.mio.core.plugin

// 桌面 JVM 单测别名：直接复用生产跨进程 NodeJsSandboxEngine，保证所有插件桥接与样例包单测直击真实引擎。
internal fun NodeTestJsEngine(): PluginJsEngine = NodeJsSandboxEngine()
