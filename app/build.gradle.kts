plugins {
    alias(libs.plugins.agp.app)
    alias(libs.plugins.lsplugin.resopt)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.parcelize)
    alias(libs.plugins.compose.compiler)
}

val moduleBuildTimestamp = System.currentTimeMillis()
val moduleBuildIdBase = "b$moduleBuildTimestamp"

android {
    namespace = "moe.chenxy.huaweipods"
    // COUI 0.0.1-alpha17 的 aarMetadata 要求 compileSdk 37.1（minorApiLevel = 1）
    compileSdk = 37
    compileSdkMinor = 1
    buildToolsVersion = "37.0.0"
    ndkVersion = "27.2.12479018"

    signingConfigs {
        // 仓库内置固定 debug keystore：CI 每次构建签名一致，重新安装可直接覆盖升级。
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    defaultConfig {
        applicationId = "io.github.artifical0.huaweipods.coloros"
        minSdk = 35
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 34
        versionName = "1.9.4.1-coui"
        buildConfigField("long", "BUILD_TIMESTAMP", moduleBuildTimestamp.toString())
        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                arguments("-DANDROID_STL=c++_static")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        debug {
            val moduleBuildId = "$moduleBuildIdBase-debug"
            buildConfigField("String", "MODULE_BUILD_ID", "\"$moduleBuildId\"")
            manifestPlaceholders["moduleBuildId"] = moduleBuildId
            isDebuggable = true
            isMinifyEnabled = false
            versionNameSuffix = "-debug"
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        release {
            val moduleBuildId = "$moduleBuildIdBase-release"
            buildConfigField("String", "MODULE_BUILD_ID", "\"$moduleBuildId\"")
            manifestPlaceholders["moduleBuildId"] = moduleBuildId
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    dependenciesInfo.includeInApk = false

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/**.version"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
            excludes += "okhttp3/**"
            excludes += "kotlin/**"
            excludes += "org/**"
            excludes += "**.properties"
            excludes += "**.bin"
            excludes += "kotlin-tooling-metadata.json"
        }
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(JavaVersion.VERSION_21.majorVersion)
    }
}

kotlin {
    jvmToolchain(JavaVersion.VERSION_21.majorVersion.toInt())
}

configurations.configureEach {
    exclude(group = "androidx.lifecycle", module = "lifecycle-viewmodel-ktx")
}

dependencies {
    implementation(libs.coreKtx)
    // 正式版按 API 102 编译以支持热重载，并在运行时兼容 101 框架；协议采集 Debug 版固定 API 101。
    debugCompileOnly(libs.libxposedApi)
    debugImplementation(libs.libxposedService)
    releaseCompileOnly(libs.libxposedApi102)
    releaseImplementation(libs.libxposedService102)
    implementation(libs.kotlinx.serialization.json)
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")

    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.androidx.activity.compose)

    // MIUIX
    implementation(libs.miuix)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.navigation3.ui)

    // COUI-Kit（ColorOS 17「凝光视效」）用于 A3 开盖底部弹窗。
    // miuix-navigation3-ui 0.9.2 已内置 androidx.navigation3 的 ui 类，与 COUI 传递引入的
    // 官方 navigation3-ui 1.2.1 冲突（checkReleaseDuplicateClasses）；这里排除官方 nav3，
    // 运行时沿用 miuix 内置版本。A3 弹窗不依赖 COUI 的 Nav3 转场 API。
    implementation(libs.coui) {
        exclude(group = "androidx.navigation3")
    }

    // Navigation3
    implementation(libs.navigation3.runtime)

    // HyperOS Focus Island API
}

configurations.matching { it.name.startsWith("release") }.configureEach {
    resolutionStrategy.force(
        "io.github.libxposed:api:${libs.versions.libxposedApi102.get()}",
        "io.github.libxposed:service:${libs.versions.libxposedService102.get()}"
    )
}
