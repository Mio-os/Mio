plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.mine.minechat.core.repository"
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
    api(project(":core:domain"))
    api(project(":core:model"))

    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":core:network"))
    implementation(project(":core:session"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.koin.core)
    // androidContext()：AttachmentRepositoryImpl 需要私有目录根（filesDir/cacheDir）
    implementation(libs.koin.android)
    implementation(libs.kotlinx.serialization.json)

    // 纯 JVM 单测（flattenTimeline 消息树时间线重组 + 摘要插入/展开往返，纯 Kotlin 逻辑）
    // runBlocking 显式声明：测试直接依赖它，不靠「testImplementation 恰好继承了 implementation」
    testImplementation(libs.okhttp)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.androidx.datastore.preferences)
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

// The same loopback TLS fixture and sample MP4 exercise transport and durable recovery.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().matching { it.name.endsWith("UnitTestKotlin") }.configureEach {
    source(project(":core:network").file("src/test/java/com/mine/minechat/core/network/imagegen/advanced/ImageTestServer.kt"))
}
tasks.withType<Test>().configureEach {
    val clip = project(":core:network").file("src/test/resources/seedance/sample.mp4")
    inputs.file(clip)
    systemProperty("minechat.fixture.mp4", clip.absolutePath)
}
