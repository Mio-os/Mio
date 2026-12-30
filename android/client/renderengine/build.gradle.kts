plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.mine.mio.core.renderengine"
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

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":api:model"))
    // ===== 公式引擎（自研适配层 com.mine.mio.core.renderengine.latex，详见 README.md 与 android/THIRD_PARTY_NOTICES.md）=====
    // huarangmeng/latex（MIT）：renderer 单坐标；latex-parser / latex-base 经其 api 传递暴露，不重复声明。
    // api 而非 implementation：适配层公开签名需要向 feature 层透传（feature 只 import 适配层，不碰 com.hrm.*）。
    api(libs.hrm.latex.renderer)

    // 适配层所需 Compose 基础设施（BOM 统一版本，与全项目同源）
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.material3)

    // ===== markdown 引擎（vendored JetBrains/markdown，org.intellij.markdown 原包名）=====
    // 零依赖纯 Kotlin，无需任何外部坐标（详见 README.md）。
}
