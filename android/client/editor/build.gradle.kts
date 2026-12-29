plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.mine.mio.core.editor"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 26
        // Compose 渲染冒烟：编辑面是全 feature 消费的跨页面风险源，与 core:designsystem 同口径
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
    }
}

dependencies {
    api(project(":api:model"))
    // 语法着色引擎（token 流；本模块只消费公开 API，不伸手进 core/ 内部类型）
    api(project(":client:highlight"))
    implementation(project(":client:designsystem"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.kotlinx.coroutines.core)
    // BackHandler（脏态返回拦截）：与 core:designsystem 同口径，本模块不重复自带一份返回闸
    implementation(libs.androidx.activity.compose)

    debugImplementation(libs.androidx.ui.tooling)

    // 纯 JVM 单测：文本模型 / 行索引 / 格式识别 / 编码检测 / 容量策略全是纯 Kotlin
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(project(":client:color"))
    testImplementation(project(":client:stylepacks"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
