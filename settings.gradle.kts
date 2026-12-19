pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

rootProject.name = "Mio"

// ---- 宿主可执行壳 ----
include(":app")
include(":app:baselineprofile") // Baseline Profile 生成模块（2026-10-05 激活：已接线进 :app 依赖，产物并入 release 合并链）

// ---- 领地 1：core/（客户端契约、协议客户与跨端公共能力；后端真核由 Rust core-rs/ 唯一承载）----
include(":core:model")
include(":core:comfy")
include(":core:domain")
include(":core:server-api")
include(":core:tools")
include(":core:workenv")
include(":core:device")
include(":core:plugin")
include(":core:browser-core")
include(":core:remote")

// ---- 领地 2：client/（跨 feature 共享 UI 与端侧表现层，Server 绝对禁止依赖）----
include(":client:designsystem")
include(":client:renderengine")
include(":client:contentui")
include(":client:editor") // 高级文本编辑器（分块虚拟化 + 编码层 + 格式识别）
include(":client:mediaview")
include(":client:websandbox") // 公共受控 WebView 沙箱底座（供富内容 / 插件独立页 / MCP Apps 共用）
include(":client:comfyeditor")
include(":client:highlight")
include(":client:pets-core")
include(":client:datastore") // 纯客户端本机 UI 偏好（主题/字体/特效/桌宠/活跃统计）与同步镜像

// ---- 领地 3：platform/android/（Android 宿主机平台适配插头 + 嵌入式 Rust FFI 桥）----
include(":platform:android:tools-android")
include(":platform:android:workenv-android")
include(":platform:android:browser")
include(":platform:android:mobile")
include(":platform:android:audio")
include(":platform:android:rustcore")

// ---- Android 业务页面（只插 core 契约 + client，禁止 feature 间互依赖）----
include(":feature:chat")
include(":feature:browser")
include(":feature:settings")
include(":feature:imagegen")
include(":feature:videogen")
include(":feature:creation")
include(":feature:provider")
include(":feature:assistant")
include(":feature:datadetails")
include(":feature:datamanage")
include(":feature:tools")
include(":feature:netcapture")
include(":feature:logcat")
include(":feature:preset")
include(":feature:regex")
include(":feature:userprofile")
include(":feature:knowledge")
include(":feature:memory")
include(":feature:skill")
include(":feature:home")
include(":feature:pets")
include(":feature:workenv")
include(":feature:globalconfig")
include(":feature:voice")
include(":feature:automation")
