// Baseline Profile 生成模块（对齐 MR app/baselineprofile，2026-09-21 建立；2026-10-05 激活接线：
// settings.gradle.kts 已 include、:app 已挂 baselineProfile 工件依赖，日常构建零成本参与配置）。
// 真机生成流程：连 API 33+（或 rooted 28+）真机 → gradle 伞任务
// :app:generateReleaseBaselineProfile（构建+装机+跑生成器+合并一步到位；注意伞任务在 :app 上）→
// 产物自动并入 :app 的 art profile 合并链（与 app/src/main/baseline-prof.txt 种子取并集）。
// Kotlin 由 AGP 9 内置支持编译（全项目模块同形态，不挂 kotlin-android 插件）。
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.mine.minechat.baselineprofile"
    compileSdk = 37

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        minSdk = 28
        targetSdk = 36

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
}

// Baseline Profile 插件配置：真机直连生成（不用模拟器——采集的热点要代表真实设备性能）
baselineProfile {
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.junit)
    implementation(libs.androidx.espresso.core)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}

// 被测包名经 instrumentation 参数下发（生成器/基准测试从 arguments 读 targetAppId）
androidComponents {
    onVariants { v ->
        val artifactsLoader = v.artifacts.getBuiltArtifactsLoader()
        v.instrumentationRunnerArguments.put(
            "targetAppId",
            v.testedApks.map { artifactsLoader.load(it)?.applicationId }
        )
    }
}
