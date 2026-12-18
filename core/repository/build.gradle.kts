plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.pitest)
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core:domain"))
    api(project(":core:model"))

    implementation(project(":core:database"))
    implementation(project(":core:network"))
    implementation(project(":core:session"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.koin.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.okhttp)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.kotest.property.jvm)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    pitest(libs.pitest.kotlin.plugin)
}

pitest {
    pitestVersion.set("1.23.0")
    junit5PluginVersion.set("1.2.3")
    useClasspathFile.set(true)
    timestampedReports.set(false)
    outputFormats.set(listOf("XML", "HTML"))
    targetClasses.set(listOf("com.mine.mio.core.repository.*"))
    avoidCallsTo.set(setOf("kotlin.jvm.internal", "kotlinx.coroutines", "kotlin.coroutines"))
    threads.set(2)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

// The same loopback TLS fixture and sample MP4 exercise transport and durable recovery.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().matching { it.name == "compileTestKotlin" }.configureEach {
    source(project(":core:network").file("src/test/java/com/mine/mio/core/network/imagegen/advanced/ImageTestServer.kt"))
}
tasks.withType<Test>().configureEach {
    val clip = project(":core:network").file("src/test/resources/seedance/sample.mp4")
    inputs.file(clip)
    systemProperty("mio.fixture.mp4", clip.absolutePath)
}
