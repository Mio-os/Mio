plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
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
    implementation(project(":core:model"))
    implementation(project(":core:domain"))
    implementation(project(":core:session"))
    implementation(project(":core:agent"))
    implementation(project(":core:kernel"))
    implementation(project(":core:runtime"))
    implementation(project(":core:flow"))
    implementation(project(":core:automation"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":core:network"))
    implementation(project(":core:repository"))
    implementation(project(":core:tools"))
    implementation(project(":core:browser-core"))
    implementation(project(":core:plugin"))
    implementation(project(":core:knowledge"))
    implementation(project(":core:workenv"))
    implementation(project(":core:device"))
    implementation(project(":core:memory"))
    implementation(project(":core:skill"))
    implementation(project(":core:backup"))
    implementation(project(":core:server-api"))
    implementation(project(":core:server"))
    implementation(project(":core:remote"))

    implementation(libs.koin.core)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.androidx.sqlite.bundled.jvm)
}

tasks.test {
    useJUnitPlatform()
}
