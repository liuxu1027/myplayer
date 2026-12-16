plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release APKs must use the project's dedicated release key. Debug signing is
// intentionally never used as a silent fallback for a release artifact.
val releaseKeystoreFile: java.io.File =
    System.getenv("RELEASE_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }?.let { file(it) }
        ?: file("release.keystore")
val releaseStorePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("RELEASE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")
val hasReleaseSigning = releaseKeystoreFile.isFile
    && !releaseStorePassword.isNullOrBlank()
    && !releaseKeyAlias.isNullOrBlank()
    && !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "com.example.myplayer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.liuxu1027.myplayer"
        minSdk = 23
        targetSdk = 35
        // CI 自动递增：versionCode = 构建号，versionName = 0.1.构建号；本地构建回退 3 / 0.1.2
        val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        versionCode = buildNumber ?: 3
        versionName = if (buildNumber != null) "0.1.$buildNumber" else "0.1.2"
        // Must match mpv-android's NDK r30 used to build libmpv.so.
        ndkVersion = "30.0.16248370"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += "-DANDROID_STL=c++_shared"
            }
        }
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

// Fail the release task itself when signing credentials are absent or invalid.
// Debug builds and unit tests remain available on machines without the key.
tasks.configureEach {
    if (name == "assembleRelease" || name == "bundleRelease") {
        doFirst {
            check(hasReleaseSigning) {
                "Release signing is not configured. Provide RELEASE_KEYSTORE_FILE, " +
                    "RELEASE_KEYSTORE_PASSWORD, RELEASE_KEY_ALIAS and RELEASE_KEY_PASSWORD."
            }
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    // 文件页/底部导航的线条图标（Outlined）：Folder、FolderOpen、MusicNote、PlayCircle、
    // Public、Language 只在 extended 里，core 里只有 Home/Settings/Search/PlayArrow 等常用项
    //（已核对官方 Icons.Outlined API 文档）。版本由 compose-bom 管理。
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    // 字幕文件夹用 DocumentFile.fromTreeUri 列文件（选字幕窗口/同名自动加载）
    implementation("androidx.documentfile:documentfile:1.0.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
