plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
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

application {
    mainClass.set("com.mine.mio.server.MainKt")
    applicationName = "mio-server"
}

base {
    archivesName.set("mio-server")
}

dependencies {
    implementation(project(":core:assembly"))
    implementation(project(":core:model"))
    implementation(project(":core:domain"))
    implementation(project(":core:server-api"))
    implementation(project(":core:server"))
    implementation(project(":core:runtime"))
    implementation(project(":core:database"))
    implementation(project(":core:browser-core"))
    implementation(project(":core:knowledge"))
    implementation(project(":core:memory"))
    implementation(project(":core:automation"))
    implementation(project(":core:backup"))

    implementation(libs.koin.core)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    runtimeOnly(libs.androidx.sqlite.bundled.jvm)
    runtimeOnly(libs.slf4j.simple)

    testImplementation(project(":core:remote"))
    testImplementation(project(":core:plugin"))
    testImplementation(project(":core:tools"))
    testImplementation(project(":core:workenv"))
    testImplementation(project(":core:network"))
    testImplementation(project(":core:repository"))
    testImplementation(libs.okhttp)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.junit.jupiter.api)
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
