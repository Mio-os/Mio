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

rootProject.name = "MineChat"
include(":app")
include(":core:model")
include(":core:domain")
include(":core:database")
include(":core:datastore")
include(":core:network")
include(":core:tools")
include(":core:knowledge")
include(":core:workenv")
include(":core:repository")
include(":core:designsystem")
include(":core:renderengine")
include(":core:highlight")
include(":feature:chat")
include(":feature:settings")
include(":feature:provider")
include(":feature:assistant")
include(":feature:datadetails")
include(":feature:tools")
include(":feature:netcapture")
include(":feature:logcat")
include(":feature:preset")
include(":feature:worldbook")
include(":feature:regex")
include(":feature:userprofile")
include(":feature:knowledge")
include(":feature:home")
include(":feature:workenv")
