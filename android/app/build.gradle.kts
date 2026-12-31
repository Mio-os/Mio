plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    // P7 Phase D：AppFunctions KSP 编译器（跨 app 发现与调用内核）
    alias(libs.plugins.kotlin.ksp)
    // Baseline Profile 消费方插件（2026-10-05 激活）：注册 baselineProfile 依赖配置 + 把生成模块
    // 产物并进 release 的 art profile 合并链（与 src/main/baseline-prof.txt 种子取并集）
    alias(libs.plugins.baselineprofile)
}

import java.io.File
import java.util.Properties
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

val repoRoot: File = rootProject.projectDir.parentFile

fun resolveFromRepoRoot(path: String): File {
    val candidate = File(path)
    return if (candidate.isAbsolute) candidate else File(repoRoot, path)
}

val releaseKeystoreProperties = Properties().apply {
    val file = File(repoRoot, "keystore/keystore.properties")
    if (file.isFile) {
        file.inputStream().use { load(it) }
    }
}

val requireReleaseSigning =
    (providers.gradleProperty("mioRequireReleaseSigning").orNull
        ?: System.getenv("MIO_REQUIRE_RELEASE_SIGNING"))
        .equals("true", ignoreCase = true)

val releaseSigningReady: Boolean = run {
    val storePath = releaseKeystoreProperties.getProperty("STORE_FILE")?.trim().orEmpty()
    val storePassword = releaseKeystoreProperties.getProperty("STORE_PASSWORD")?.trim().orEmpty()
    val keyAlias = releaseKeystoreProperties.getProperty("KEY_ALIAS")?.trim().orEmpty()
    val keyPassword = releaseKeystoreProperties.getProperty("KEY_PASSWORD")?.trim().orEmpty()
    val ready = storePath.isNotEmpty() &&
        storePassword.isNotEmpty() &&
        keyAlias.isNotEmpty() &&
        keyPassword.isNotEmpty() &&
        resolveFromRepoRoot(storePath).isFile
    if (requireReleaseSigning && !ready) {
        throw GradleException(
            "Formal Android release signing is required (mioRequireReleaseSigning=true), " +
                "but keystore/keystore.properties or its STORE_FILE/credentials are missing."
        )
    }
    ready
}

val resolvedVersionName: String =
    (providers.gradleProperty("mioVersionName").orNull
        ?: System.getenv("MIO_VERSION_NAME"))
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "0.0.1-beta.1"

val resolvedVersionCode: Int =
    (providers.gradleProperty("mioVersionCode").orNull
        ?: System.getenv("MIO_VERSION_CODE"))
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { raw ->
            raw.toIntOrNull()?.takeIf { it > 0 }
                ?: throw GradleException("Invalid mioVersionCode: $raw (must be positive integer)")
        }
        ?: 1

android {
    namespace = "com.mine.mio"
    // 37.1（minorApiLevel=1）：a2ui alpha 工件的 minCompileSdk 硬要求（消费 feature:chat 传递面，2026-11-12 A2UI 迁入）
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.mine.mio"
        minSdk = 26
        targetSdk = 36
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        release {
            signingConfig = if (releaseSigningReady) {
                signingConfigs.create("release") {
                    storeFile = resolveFromRepoRoot(releaseKeystoreProperties.getProperty("STORE_FILE").trim())
                    storePassword = releaseKeystoreProperties.getProperty("STORE_PASSWORD").trim()
                    keyAlias = releaseKeystoreProperties.getProperty("KEY_ALIAS").trim()
                    keyPassword = releaseKeystoreProperties.getProperty("KEY_PASSWORD").trim()
                }
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            // 默认关闭 release profileable；真机 Perfetto / simpleperf 采样时通过 `-Pmio.profileable=true` 显式开启。
            isProfileable = providers.gradleProperty("mio.profileable").map(String::toBoolean).getOrElse(false)
            ndk {
                abiFilters += "arm64-v8a"
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // Baseline Profile 生成专用构建型（2026-09-21）：可 profile + 不混淆不压缩（保留原类名
        // 供 macrobenchmark 采集）+ debug 签名；仅供 app/baselineprofile 生成模块真机采集时使用，不出包
        create("baseline") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            isMinifyEnabled = false
            isShrinkResources = false
            isProfileable = true
            signingConfig = signingConfigs.getByName("debug")
        }
        // P1-1 诊断期（2026-11-01）：debug 与 release 共用同一签名，才能 `adb install -r` 覆盖保数据
        // （debug 原本用 debug key，与 release 签名不一致会被拒装；卸载重装 = 清数据）。
        // 只影响本机构建；StrictMode 由 FLAG_DEBUGGABLE 门控，release 零开销。
        debug {
            signingConfig = if (releaseSigningReady) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/INDEX.LIST"
            excludes += "/META-INF/io.netty.versions.properties"
        }
        // 原生可执行二进制（:platform:container jniLibs 伪装 lib*.so，见 docs/guides/ops-and-build.md）：
        // useLegacyPackaging = true 让 .so 安装期解压落盘 nativeLibraryDir——压缩在 APK 内不解压则不可 exec
        jniLibs {
            useLegacyPackaging = true
        }
    }
    // P1-3：全量 lint 进门禁。存量 warning 冻结在 lint-baseline.xml，只拦**新增**；
    // 版本更新类提示不进基线（每天在变、不影响正确性）。
    lint {
        baseline = file("lint-baseline.xml")
        warningsAsErrors = true
        abortOnError = true
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
    }
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
    }
}

// APK 输出文件名：mio-<类型>-<年月日>-<时>-<分>.apk（如 mio-release-20260909-20-14.apk）
// 时间戳在配置阶段生成 = 本次构建启动时间（未开 configuration cache，每次构建都会刷新）
androidComponents {
    onVariants { variant ->
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HH-mm"))
        variant.outputs.forEach { output ->
            output.outputFileName.set("mio-${variant.buildType}-$stamp.apk")
        }
    }
}

dependencies {
    implementation(project(":api:model"))
    implementation(project(":api:contract"))
    implementation(project(":api:protocol"))
    implementation(project(":api:remote"))
    implementation(project(":platform:tools"))
    implementation(project(":platform:browser"))
    implementation(project(":platform:container"))
    // 通用文本编辑页（输入框放大 → 全屏编辑器路由装配）
    implementation(project(":client:editor"))
    implementation(project(":platform:mobile"))
    implementation(project(":platform:rustcore"))
    implementation(project(":feature:automation"))
    implementation(project(":client:datastore"))
    implementation(project(":client:color"))
    implementation(project(":client:designsystem"))
    implementation(project(":client:stylepacks"))

    implementation(project(":feature:chat"))
    implementation(project(":feature:browser"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:imagegen"))
    implementation(project(":feature:videogen"))
    implementation(project(":feature:creation"))
    implementation(project(":feature:provider"))
    implementation(project(":feature:assistant"))
    implementation(project(":feature:datadetails"))
    implementation(project(":feature:datamanage"))
    implementation(project(":feature:tools"))
    implementation(project(":feature:netcapture"))
    implementation(project(":feature:logcat"))
    implementation(project(":feature:preset"))
    implementation(project(":feature:regex"))
    implementation(project(":feature:userprofile"))
    implementation(project(":feature:knowledge"))
    implementation(project(":feature:memory"))
    implementation(project(":feature:skill"))
    implementation(project(":feature:container"))
    implementation(project(":feature:home"))
    implementation(project(":feature:pets"))
    implementation(project(":feature:globalconfig"))
    implementation(project(":feature:voice"))

    implementation(libs.androidx.core.ktx)
    // 静态系统启动屏：Theme.SplashScreen 父主题 + installSplashScreen() 交接（API<31 由兼容层模拟启动屏）
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.profileinstaller)
    // Baseline Profile 工件接线（2026-10-05 激活，用户令）：生成模块产出的 profile 自动并入
    // release 构建（与 app/src/main/baseline-prof.txt 手写种子取并集）；采集 = 真机（API 33+ 或
    // rooted 28+）跑 :app:generateReleaseBaselineProfile，验证 = StartupBenchmarks
    baselineProfile(project(":app:baselineprofile"))
    // 品牌 logo SVG（assets/icons）在 App 启动时经 Coil 解码：SingletonImageLoader（coil-compose 提供）+ SvgDecoder（coil-svg）
    implementation(libs.coil.compose)
    implementation(libs.coil.svg)
    // 动态图（背景图支持动态 WebP / GIF）：AnimatedImageDecoder（coil-gif）——静态 ImageDecoder
    // 走 decodeBitmap 只取首帧，动态能力必须由本模块接 decodeDrawable（2026-10-23 用户令先支持、不做兜底）
    implementation(libs.coil.gif)
    // 背景图 URL（http/https）加载：coil-network-okhttp 提供的 OkHttpNetworkFetcherFactory
    implementation(libs.coil.network.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)
    // P7 Phase D：AppFunctions（跨 app 发现与调用内核）
    implementation(libs.androidx.appfunctions)
    ksp(libs.androidx.appfunctions.compiler)

    debugImplementation(libs.androidx.ui.tooling)
    testImplementation(libs.junit.jupiter.api)
    // Koin 图静态校验门禁（KoinGraphVerifyTest）：缺绑定/反射参数无定义在测试期拦截
    testImplementation(libs.koin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
