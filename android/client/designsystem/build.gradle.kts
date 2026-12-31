plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

import com.android.build.api.variant.HostTestBuilder
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
    }
}

android {
    namespace = "com.mine.mio.core.designsystem"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 26
        // Compose 渲染冒烟（③-3b，2026-09-26 立项）：共享件（EntityCard/ModelCard/ModelSelectMenu/
        // CursorFollowTextField）被全部 feature 消费，是 ④ 拆包 B批的跨页面风险源——拆包前后各跑一遍真机冒烟
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
    }
}

dependencies {
    api(project(":api:model"))
    api(project(":client:datastore"))

    // 毛玻璃配方上提（theme/GlassStyle.kt，2026-10-02 两次法则：chat 玻璃面 7 处 + AppSnackbar）：
    // api 而非 implementation——公共签名类型（HazeState/HazeBlurStyle）须对全部消费方编译期可见
    api(libs.haze)
    api(libs.haze.blur)
    api(libs.haze.blur.material3)
    // 液态玻璃导航栏（NavBarMode.Glass 专用，与 haze 职责独立）
    api(libs.backdrop)

    implementation(platform(libs.androidx.compose.bom))
    // 浮层收口件 AppPopover 的返回键归属（BackHandler）——无焦点浮层收不到返回键，
    // 归属必须由收口件统一承担，宿主否则要逐处手补（2026-11-13）
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.coil.compose)
    implementation(libs.coil.svg)
    // 材质配置编解码（P5）：运行时 JsonObject API，零注解零插件
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.ui.tooling.preview)

    debugImplementation(libs.androidx.ui.tooling)
    // createComposeRule 的宿主 ComponentActivity 由 ui-test-manifest 提供（仅 debug 变体，不进 release）
    debugImplementation(libs.androidx.ui.test.manifest)

    // 真机 Compose 冒烟（ui-test-junit4 版本由 Compose BoM 管，同 ui-test-manifest 写法；
    // androidTestImplementation 继承 implementation ⇒ BoM/material3 传递可得，无需重复声明）
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.ui.test.junit4)

    // 纯 JVM 单测（SVG 剪影判定等纯文本逻辑，见 SvgSilhouette.kt）
    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(kotlin("reflect"))
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}