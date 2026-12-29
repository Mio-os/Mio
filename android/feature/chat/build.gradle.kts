plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

android {
    namespace = "com.mine.mio.feature.chat"
    // A2UI 渲染件（2026-11-12 正式迁入）：a2ui alpha 的 compileSdk 37.1 硬要求，仅本模块吃、不外溢
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 26
        // Compose 渲染冒烟（③-3b，2026-09-26 立项）：聊天页热路径组件是 ④ 拆包 B批最高风险区，
        // 拆包前后各跑一遍真机冒烟（假 UiState 渲染不崩 + 关键节点在）= 机器替 eyeball
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // BuildConfig.DEBUG：热路径日志埋点的 release 侧闸门。本模块原先未生成 BuildConfig；开启后
        // release 包里 DEBUG 是编译期常量 false ⇒ R8 常量折叠把 `if (BuildConfig.DEBUG)` 整段（连同
        // 喂给 Log.d 的字符串拼接）移除，**无需** -assumenosideeffects（基线规则也没配，故 Log.d 本身永不被剥）
        buildConfig = true
    }

    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
    }

    // 稳定性契约（compose_stability.conf）由根 build.gradle.kts subprojects 对全仓 Compose 模块统一注入。

    testOptions {
        // JVM 单测会踏进 debug 日志路径（groupMessageParts → logPartBlocks → android.util.Log）：
        // 桩返回默认值而非抛「not mocked」——只影响单测进程，release/真机行为零变化
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":api:model"))
    implementation(project(":api:contract"))
    implementation(project(":client:audio"))
    implementation(project(":client:designsystem"))
    implementation(project(":client:mediaview"))
    implementation(project(":client:websandbox"))
    // 消息编辑 → 全屏编辑器（EditorSource 契约 + 会话注册）
    implementation(project(":client:editor"))
    implementation(project(":client:renderengine"))
    implementation(project(":client:contentui"))
    implementation(project(":client:highlight"))
    // A2UI（已迁入本模块 message/parts/a2ui，仅 Android 消费渲染五工件 alpha02）
    implementation(libs.a2ui.compose.runtime)
    implementation(libs.a2ui.compose.ui)
    implementation(libs.a2ui.model)
    implementation(libs.a2ui.engine)
    implementation(libs.material3.a2ui)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation.cache.window)
    // 显式声明（生成通知用到 NotificationCompat / NotificationManagerCompat / ContextCompat；原先只是传递可得）
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.coil.svg) // 富内容 ③：A 类快照 SVG 矢量解码（D12）
    implementation(libs.androidx.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.reorderable)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)
    implementation(libs.jsoup)
    implementation(libs.androidx.webkit) // 富内容 ③：WebViewAssetLoader + WebMessageListener（A 壳数据通道）
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.haze.blur.material3)

    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)

    // 真机 Compose 冒烟（版本全由 Compose BoM / 既有 catalog 条目管；androidTestImplementation
    // 继承 implementation ⇒ BoM 与五个 core 模块传递可得）
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(project(":client:color"))
    androidTestImplementation(project(":client:stylepacks"))

    // 纯 JVM 单测（richtext HTML 渲染：透传探针 / 样式子集解析等纯 Kotlin 逻辑，不触 android.util.Log）
    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.kotlinx.coroutines.test) // 协调器虚拟时钟（runTest/advanceTimeBy）
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(project(":client:color"))
    testImplementation(project(":client:stylepacks"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
