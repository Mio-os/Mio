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
include(":server")
include(":app:baselineprofile") // Baseline Profile 生成模块（2026-10-05 激活：已接线进 :app 依赖，产物并入 release 合并链）

// ---- 领地 1：core/（无头共享内核 = Server 真核，100% 纯 JVM / KMP，零 Android、零 UI、零 DataStore）----
include(":core:model")
include(":core:comfy")
include(":core:domain")
include(":core:server-api")
include(":core:a2ui") // A2UI 愈合器（自研、独立可删位）
include(":core:database")
include(":core:knowledge")
include(":core:memory")
include(":core:session")
include(":core:backup")
include(":core:network")
include(":core:repository")
include(":core:agent")
include(":core:kernel")
include(":core:runtime")
include(":core:flow")
include(":core:automation")
include(":core:tools")
include(":core:workenv")
include(":core:device")
include(":core:plugin")
include(":core:skill")
include(":core:browser-core")
include(":core:server")
include(":core:remote")
include(":core:assembly")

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

// ---- 领地 3：platform/android/（Android 宿主机平台适配插头）----
include(":platform:android:repository-android")
include(":platform:android:tools-android")
include(":platform:android:knowledge-android")
include(":platform:android:plugin-android")
include(":platform:android:workenv-android")
include(":platform:android:browser")
include(":platform:android:mobile")
include(":platform:android:audio")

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
include(":feature:worldbook")
include(":feature:regex")
include(":feature:userprofile")
include(":feature:knowledge")
include(":feature:memory")
include(":feature:skill")
include(":feature:home")
include(":feature:pets")
include(":feature:workenv")
include(":feature:globalconfig")
include(":feature:flow")
include(":feature:voice")
include(":feature:automation")
