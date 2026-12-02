plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.mine.mio.core.mobile"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 26
        // Shizuku UserService 按类名反射加载 + AIDL 按名匹配，release 混淆需 keep（见 consumer-rules.pro）
        consumerProguardFiles("consumer-rules.pro")
    }

    buildFeatures {
        // Shizuku UserService 接口（IMobileShellService）
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:device"))
    api(project(":client:datastore"))
    implementation(project(":core:domain"))
    implementation(project(":core:model"))

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    // ADB 通道（M3）：Shizuku（shell uid 执行 input/uiautomator/am 等；provider 提供 ShizukuProvider 类）
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    // 纯 JVM 单测（MobileUiTree 序列化/裁剪）
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
