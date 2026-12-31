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
include(":app:baselineprofile")

// ---- L0-L2：api/（纯 JVM Android 客户端契约、线协议与 REST/SSE 客户端；后端真核由 core/ 唯一承载）----
include(":api:model")
include(":api:contract")
include(":api:protocol")
include(":api:remote")

// ---- L3A：client/（跨 feature 共享 UI 与端侧客户端组件库）----
include(":client:color")
include(":client:designsystem")
include(":client:stylepacks")
include(":client:renderengine")
include(":client:contentui")
include(":client:editor")
include(":client:mediaview")
include(":client:websandbox")
include(":client:comfyeditor")
include(":client:highlight")
include(":client:pets-core")
include(":client:datastore")
include(":client:audio")

// ---- L3B：platform/（Android 宿主机 JNI 9 域原生插头）----
include(":platform:rustcore")
include(":platform:browser")
include(":platform:mobile")
include(":platform:container")
include(":platform:tools")

// ---- L4：feature/（Android 业务页面，互不依赖且严禁触达 :api:remote / :api:protocol / :platform:* [仅 :feature:browser 例外]）----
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
include(":feature:container")
include(":feature:globalconfig")
include(":feature:voice")
include(":feature:automation")
