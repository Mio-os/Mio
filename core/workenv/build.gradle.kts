plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.mine.minechat.core.workenv"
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

    packaging {
        jniLibs {
            // 测试 APK 也解压真二进制进 nativeLibraryDir（CapabilityProbeSmokeTest app-uid 真 exec 消费；
            // 消费方 app 侧同名配置见 app/build.gradle.kts，ops.md §1.5）
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:model"))

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.koin.core)
    implementation(libs.koin.android)

    // 纯 JVM 单测（PathGuard / GlobMatcher / EditPatcher / FileOps / KotlinSearch / Meta / rg argv）
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)

    // 真机 symlink 冒烟（T19 · 2026-10-05）：JVM 环境性跳过的三例（Windows symlink 权限）在 Android 真跑
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
