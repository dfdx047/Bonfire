import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val cmakeDir: String? = localProperties.getProperty("cmake.dir")
fun cmakeVersionOf(binary: String): String? = try {
    val output = providers.exec {
        commandLine(binary, "--version")
        isIgnoreExitValue = true
    }.standardOutput.asText.get()
    Regex("""cmake version (\d+\.\d+\.\d+)""").find(output)?.groupValues?.get(1)
} catch (e: Exception) {
    null
}
val cmakeVersionFromDir: String? =
    if (cmakeDir != null) cmakeVersionOf("$cmakeDir/bin/cmake") else cmakeVersionOf("cmake")

val hasNativeReady = rootProject.file("external/rexglue-sdk/CMakeLists.txt").isFile &&
    (rootProject.file("generated/ds1/sources.cmake").isFile || rootProject.file("generated/ds2/sources.cmake").isFile)
val uiOnly = when (project.findProperty("ds.uiOnly") as String?) {
    "true" -> true
    "false" -> false
    else -> !hasNativeReady
}
val buildDs1 = !uiOnly && (project.findProperty("ds.buildDs1") as String?) != "false" &&
    rootProject.file("generated/ds1/sources.cmake").isFile
val buildDs2 = !uiOnly && (project.findProperty("ds.buildDs2") as String?) == "true" &&
    rootProject.file("generated/ds2/sources.cmake").isFile
val march = (project.findProperty("ds.march") as String?) ?: "armv8-a"

android {
    namespace = "com.dfdx047.darksouls"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.dfdx047.darksouls"
        minSdk = 30
        targetSdk = 35
        versionCode = 7
        versionName = "0.4.1-test-ds1-ds2"

        buildConfigField("boolean", "NATIVE_READY", (!uiOnly).toString())
        buildConfigField("boolean", "HAS_DS1", buildDs1.toString())
        buildConfigField("boolean", "HAS_DS2", buildDs2.toString())

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        if (!uiOnly) {
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DANDROID_STL=c++_shared",
                        "-DCMAKE_BUILD_TYPE=Release",
                        "-DCMAKE_POLICY_VERSION_MINIMUM=3.5",
                        "-DREXGLUE_ENABLE_TRACY=OFF",
                        "-DREXGLUE_BUILD_TESTS=OFF",
                        "-DDS_MARCH=$march",
                        "-DDS_BUILD_DS1=" + (if (buildDs1) "ON" else "OFF"),
                        "-DDS_BUILD_DS2=" + (if (buildDs2) "ON" else "OFF"),
                    )
                    cFlags += "-fno-omit-frame-pointer"
                    cppFlags += "-fno-omit-frame-pointer"
                    val t = mutableListOf(
                        "rexruntime", "rexgpu-xenos", "SDL3-shared",
                        "main_hook", "file_redirect_hook", "gsl_alloc_hook", "hook_impl",
                    )
                    if (buildDs1) t += "game_ds1"
                    if (buildDs2) t += "game_ds2"
                    targets += t
                }
            }
        }
    }

    if (!uiOnly) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = cmakeVersionFromDir ?: "3.31.6"
            }
        }
    }

    sourceSets {
        getByName("main") {
            // Classes Java do SDL3 (SDLActivity) sempre compiladas quando o SDK existe
            if (rootProject.file("external/rexglue-sdk/thirdparty/sdl3/android-project/app/src/main/java").isDirectory) {
                java.srcDir("../external/rexglue-sdk/thirdparty/sdl3/android-project/app/src/main/java")
            }
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    val releaseKeyFile = rootProject.file("keystore.properties")
    if (releaseKeyFile.exists()) {
        val keyProps = Properties().apply { releaseKeyFile.inputStream().use { load(it) } }
        signingConfigs.create("release") {
            storeFile = rootProject.file(keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseKeyFile.exists()) signingConfigs.getByName("release")
                else signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

tasks.configureEach {
    if (name.startsWith("buildCMake") || name.startsWith("externalNativeBuild") ||
        name.startsWith("configureCMake")
    ) {
        outputs.upToDateWhen { false }
    }
}
