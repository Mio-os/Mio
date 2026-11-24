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
include(":app")
include(":app:baselineprofile") // Baseline Profile 生成模块（2026-10-05 激活：已接线进 :app 依赖，产物并入 release 合并链；采集需真机 API 33+ 或 rooted 28+，伞任务 = :app:generateReleaseBaselineProfile）
include(":core:model")
include(":core:comfy")
include(":core:comfyeditor")
include(":core:domain")
include(":core:session")
include(":core:agent")
include(":core:kernel")
include(":core:runtime")
include(":core:flow")
include(":core:database")
include(":core:datastore")
include(":core:network")
include(":core:tools")
include(":core:browser")
include(":core:plugin")
include(":core:knowledge")
include(":core:workenv")
include(":core:audio")
include(":core:live2d")
include(":core:memory")
include(":core:mobile")
include(":core:skill")
include(":core:automation")
include(":core:repository")
include(":core:backup")
include(":core:designsystem")
include(":core:mediaview")
include(":core:websandbox") // 公共受控 WebView 沙箱底座（供富内容 / 插件独立页 / MCP Apps 共用，与 MioBrowser 严格隔离）
include(":core:renderengine")
include(":core:highlight")
include(":core:editor") // 高级文本编辑器（分块虚拟化 + 编码层 + 格式识别；面向工作区大文本）
include(":core:a2ui") // A2UI 愈合器（自研、独立可删位——官方出 Kotlin Agent SDK 时整删换 adapter，方案档案 D3）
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
