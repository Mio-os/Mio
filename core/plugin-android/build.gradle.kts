plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.mine.mio.core.plugin.android"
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
    api(project(":core:plugin"))
    // 谷歌官方 Jetpack JavaScriptEngine：基于系统 WebView V8 的跨进程隔离沙箱（零 NDK、支持 ES2023+ / MessagePort）
    api(libs.androidx.javascriptengine)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    // 真机 USB 仪器测试：验证真实 V8 JavaScriptSandbox / MessagePort / OOM 隔离与样例包端到端
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
