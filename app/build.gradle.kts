import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

// ── 签名 ───────────────────────────────────────────────────────────────
// 凭据在仓库根的 keystore.properties（已 gitignore），keystore 文件本身在仓库之外。
// 刻意让 debug 与 release 用**同一套签名**：不同签名不能互相覆盖安装，
// 切换时必须卸载 → 本地数据全丢。
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
val releaseStoreFile = keystoreProps.getProperty("storeFile")?.let { file(it) }
val hasReleaseSigning = releaseStoreFile?.exists() == true

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.zzupocket.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.zzupocket.app"
        minSdk = 31
        targetSdk = 36
        versionCode = 140
        // 版本号不带 -P6 那种阶段后缀（阶段划分是 docs 的事）；预发行用标准 rc 标记（如 0.33.0-rc1），
        // AppUpdate.compareVersions 对它有专门规则：rc < 同号正式版，正式版发布后已装 rc 的用户能看到红点。
        // ⚠️ 升级判断只认 versionCode（Android 的规则），versionName 是给人看的；
        // 所以改名号（哪怕是"变小"的数字）都不会影响覆盖安装，每次发版 versionCode 必须 +1。
        versionName = "1.3.4"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 界面只有中文（外加无语言后缀的默认资源）；不带这一行会把 AppCompat/Material
        // 自带的几十种语言一起打进 resources.arsc。纯体积优化，运行行为不变。
        resConfigs("zh")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("zzupocket") {
                storeFile = releaseStoreFile
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("zzupocket")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("zzupocket")
            } else {
                logger.lifecycle("⚠️ 未找到 keystore.properties，release 包将使用 debug 签名")
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // AGP 8.7.3 自带的 lint 用老 UAST 解析器，碰到 Kotlin 2.2 的元数据会直接崩
    // （IncompatibleClassChangeError: NonNullableMutableLiveDataDetector）。
    // 这是工具链版本错配，不是代码问题：release 构建跳过 lintVital，
    // 平时仍可手动跑 `gradlew :app:lintDebug`。等 AGP 升到与 Kotlin 2.2 配套的版本再去掉。
    lint {
        checkReleaseBuilds = false
    }
    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/DEPENDENCIES",
        )
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Room 导出 schema，便于日后写迁移。ksp{} 是项目级扩展，必须放在 android{} 之外。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)

    // 定时采样电量：学校不提供历史用电量，只能靠自己按点采样差分（每 4 小时一次）
    implementation(libs.androidx.work.runtime.ktx)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    // Liquid Glass 底栏：Kyant0/AndroidLiquidGlass 的 backdrop（Apache-2.0）。
    // 需要 Kotlin 2.2+ 与 Compose 1.9（见 gradle/libs.versions.toml 的 kotlin / composeBom）。
    implementation(libs.backdrop)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Material You 配色生成（由种子色算出整套 M3 浅/深配色，见 ui/theme/MaterialYouScheme.kt）
    implementation(libs.material.color.utilities)

    // 网络（不用 Retrofit：接口少，且 CAS 登录的 POST 走 query string，裸 OkHttp 更直接）
    implementation(libs.okhttp)
    // 快递协议层用它打请求日志（Net.kt / NetDebug），debug 包才开
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)
    // 教务原生页：把学校服务端 HTML 安全解析成结构化数据，不用 WebView 代替原生界面。
    implementation("org.jsoup:jsoup:1.18.3")

    // 快递（取件码聚合，来自 MaShangQu-APP）：
    // · zxing：取件码二维码 / CODE128 渲染
    // · webkit：顺丰极验页需要 WebViewAssetLoader 提供 https origin（assets/sf_geetest.html）
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.webkit:webkit:1.11.0")
    // 包裹缩略图 / 详情图 / 拼多多二次验证的图片选项（上游同款依赖）
    implementation("io.coil-kt:coil-compose:2.6.0")

    // 本地存储
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    // 真机自检（androidTest）：像"图书馆会话/记录接口"这类要看设备上的真实登录态与真实
    // 响应的验证，用 instrumentation 比 adb 盲点 UI 可靠得多 —— 依赖直接写死三个，
    // 不进 version catalog（仅此一处用）。
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// 单元测试把解析结果打到控制台：解析器是「对着真实抓包页面写正则」的活，
// 跑测试时能直接看到每门课解析成什么，比只看断言失败信息快得多。
tasks.withType<Test>().configureEach {
    testLogging {
        showStandardStreams = true
        events("passed", "skipped", "failed")
    }
}
