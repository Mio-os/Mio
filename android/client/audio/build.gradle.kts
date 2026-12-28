plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.mine.mio.core.audio"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":api:model"))
    implementation(project(":api:contract"))
    implementation(libs.kotlinx.coroutines.core)

    // 纯 JVM 单测（WAV 头封装是纯字节逻辑，可离线验证）
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
