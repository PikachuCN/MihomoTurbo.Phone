import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val versionPropsFile = rootProject.projectDir.parentFile?.resolve("version.properties")
val versionProps = Properties().apply {
    if (versionPropsFile != null && versionPropsFile.isFile) {
        versionPropsFile.inputStream().use { load(it) }
    }
}

fun computeVersionCode(versionName: String): Int {
    val clean = versionName.trim().removePrefix("v").removePrefix("V").substringBefore("-")
    val parts = clean.split(".")
    val major = parts.getOrNull(0)?.toIntOrNull() ?: return 1
    val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
    val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
    if (major < 0 || minor < 0 || patch < 0 || minor > 999 || patch > 999) {
        return 1
    }
    return major * 1_000_000 + minor * 1_000 + patch
}

val resolvedVersionName: String = (
    (project.findProperty("appVersionName") as String?)?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv("APP_VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() }
        ?: versionProps.getProperty("VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() }
        ?: "1.0.0"
).removePrefix("v").removePrefix("V")

val resolvedVersionCode: Int = (project.findProperty("appVersionCode") as String?)
    ?.trim()
    ?.toIntOrNull()
    ?: System.getenv("APP_VERSION_CODE")?.trim()?.toIntOrNull()
    ?: versionProps.getProperty("VERSION_CODE")?.trim()?.toIntOrNull()
    ?: computeVersionCode(resolvedVersionName)

val requestedAbis: List<String> = (project.findProperty("abiFilter") as String?)
    ?.split(",")
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    .orEmpty()

val releaseKeystorePath: String? = (project.findProperty("keystorePath") as String?)
    ?: System.getenv("MIHOMO_KEYSTORE_PATH")
val releaseKeystorePassword: String? = (project.findProperty("keystorePassword") as String?)
    ?: System.getenv("MIHOMO_KEYSTORE_PASSWORD")
val releaseKeyAlias: String? = (project.findProperty("keyAlias") as String?)
    ?: System.getenv("MIHOMO_KEY_ALIAS")
val releaseKeyPassword: String? = (project.findProperty("keyPassword") as String?)
    ?: System.getenv("MIHOMO_KEY_PASSWORD")

val hasReleaseSigning: Boolean = !releaseKeystorePath.isNullOrBlank() &&
    !releaseKeystorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "com.mihomoturbo.phone"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mihomoturbo.phone"
        minSdk = 26
        targetSdk = 35
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isShrinkResources = false
            ndk {
                abiFilters.clear()
                if (requestedAbis.isNotEmpty()) {
                    abiFilters.addAll(requestedAbis)
                } else {
                    abiFilters.addAll(listOf("arm64-v8a", "x86_64"))
                }
            }
        }

        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            ndk {
                abiFilters.clear()
                if (requestedAbis.isNotEmpty()) {
                    abiFilters.addAll(requestedAbis)
                } else {
                    abiFilters.add("arm64-v8a")
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // libmihomocore.so 已通过 build-core.ps1 强制 16KB ELF LOAD 对齐（Align=0x4000），
            // 开启压缩打包在安装解压后兼容 Android 15/16，同时将 Release APK 从约 67.3 MB 压降至约 25.4 MB
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*"
            )
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
