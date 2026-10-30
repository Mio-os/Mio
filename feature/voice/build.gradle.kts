plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

android {
    namespace = "com.mine.minechat.feature.voice"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests {
            // Robolectric 要读 Android 资源（Compose 布局离不开 theme/dimen/strings）
            isIncludeAndroidResources = true
        }
    }

    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:domain"))
    implementation(project(":core:designsystem"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)

    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)

    // 纯 JVM 单测（VM 契约：每个写口只动自己那一键 / 分段上限非数字不改 / 未选提供商时状态判据）
    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)

    /*
     * Compose 布局冒烟（Robolectric，跑在 JVM 上，不需要真机）：
     *
     * 抓的是**布局期约束违反**——双层竖向滚动 / 无限高度测量 / weight 用错 /
     * fillMaxSize 落在无界容器里。这类错误的状态机是**对的**，纯 VM 单测永远绿，
     * 但真机一进页就崩（2026-10-30 语音详情页实证）。
     *
     * ⚠ ui-test-manifest 在这里必须是 `testImplementation`（不是 debugImplementation）：
     *    Robolectric 的 `createComposeRule()` 需要宿主 ComponentActivity，
     *    debugImplementation 只进 debug APK / androidTest，JVM 单测的 classpath 拿不到。
     */
    testImplementation(libs.androidx.ui.test.junit4)
    testImplementation(libs.androidx.ui.test.manifest)
    testImplementation(libs.robolectric)
    // Robolectric 的 runner 是 JUnit4 的，而全仓跑在 JUnit5 平台上 ⇒ 挂 vintage 引擎桥接
    testRuntimeOnly(libs.junit.vintage.engine)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()

    /*
     * Robolectric 在 **Java 17+ 的模块强封装**下需要显式开口子（否则每个用例都红）：
     *
     *   IllegalAccessException: class AndroidInterceptors$FileDescriptorInterceptor
     *   cannot access class jdk.internal.access.SharedSecrets (in module java.base)
     *   because module java.base does not export jdk.internal.access to unnamed module
     *
     * 它要往 `FileDescriptor` 的私有 fd 字段里塞值来伪造 Android 的共享内存创建
     * （`ApplicationSharedMemory.create`）——这必须 `jdk.internal.access` 可导出。
     *
     * ⚠ 这些开关**只作用于 JVM 测试进程**，与 APK、运行时、构建产物一概无关。
     */
    jvmArgs(
        "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
        "--add-exports=java.base/jdk.internal.ref=ALL-UNNAMED",
        "--add-opens=java.base/java.lang=ALL-UNNAMED",
        "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
        "--add-opens=java.base/java.util=ALL-UNNAMED",
        "--add-opens=java.base/java.io=ALL-UNNAMED",
        "--add-opens=java.base/java.text=ALL-UNNAMED",
        "--add-opens=java.base/java.nio=ALL-UNNAMED",
        "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
    )
}
