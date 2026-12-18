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
    api(project(":core:model"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    // 纯 JVM 单测（golden test 对照 st_pipeline/ Python 复刻语义，见方案 §8）
    testImplementation(libs.junit.jupiter.api) // 显式压掉 kotlin-test-junit5 传递的 5.10.1（与 engine 6.1.3 对齐）
    testImplementation(kotlin("test"))
    // 虚拟时钟测挂起编排（语音合成：分段/缓存/失败语义，runTest 不依赖真实时间）
    testImplementation(libs.kotlinx.coroutines.test)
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
    val explicitTarget = (findProperty("pitestTargetClasses") as? String)?.trim().orEmpty()
    targetClasses.set(
        if (explicitTarget.isNotEmpty()) explicitTarget.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        else listOf("com.mine.mio.core.domain.*")
    )
    val explicitTests = (findProperty("pitestTargetTests") as? String)?.trim().orEmpty()
    if (explicitTests.isNotEmpty()) {
        targetTests.set(explicitTests.split(",").map { it.trim() }.filter { it.isNotEmpty() })
    }
    avoidCallsTo.set(setOf("kotlin.jvm.internal", "kotlinx.coroutines", "kotlin.coroutines"))
    threads.set(2)
}

tasks.test {
    useJUnitPlatform()
    // Forward Track 05 property-test system properties to the forked JUnit 6 test JVM
    listOf("mio.proptest.iterations", "mio.proptest.seed").forEach { key ->
        val value = System.getProperty(key)
        if (!value.isNullOrBlank()) {
            systemProperty(key, value)
            inputs.property(key, value)
        }
    }
}

// 推算跑手专用任务（不出 APK）：读用例目录的 *.case.json 清单 + ST 原生材料
// （角色卡/预设/世界书/正则导出文件），按应用同款组装语义跑 PromptBuilder 全链，
// 产出扁平化报告 → stdout + <用例目录>/out/<id>.txt。
// 用法：./gradlew :core:domain:derive [-PderiveDir=<用例目录>]
tasks.register<Test>("derive") {
    group = "verification"
    description = "管线推算跑手：用例目录 → 扁平化产出（无断言，纯输出）"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform()
    filter { includeTestsMatching("*PipelineDeriveRunnerTest*") }
    testLogging { showStandardStreams = true }
    outputs.upToDateWhen { false }
    val caseDir = (findProperty("deriveDir") as? String)?.let { file(it) }
        ?: rootProject.projectDir.resolve("docs/plans/pipeline")
    systemProperty("derive.dir", caseDir.absolutePath)
}