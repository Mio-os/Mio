plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.mine.mio.core.plugin"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // 谷歌官方 Jetpack JavaScriptEngine：基于系统 WebView V8 的跨进程隔离沙箱（零 NDK、支持 ES2023+ / MessagePort）
    api(libs.androidx.javascriptengine)
    // Tool 接口与 ToolDefinition（插件工具以 ToolSource.PLUGIN 进目录）
    api(project(":core:domain"))
    // manifest.json 解析与异步桥载荷编解码
    implementation(libs.kotlinx.serialization.json)
    // StateFlow 与协程异步桥接
    implementation(libs.kotlinx.coroutines.core)

    // 桌面 JVM 单测：清单校验 / 存储 / WebSocket 托管 / 权限门控桥 / 管理器与工具契约
    testImplementation(libs.junit.jupiter.api)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)

    // 真机 USB 仪器测试：独立测试包名验证真实 V8 JavaScriptSandbox / MessagePort / OOM 隔离与样例包端到端
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
