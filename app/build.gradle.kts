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
// DS1 PC (DFDRecomp + DXVK): -Pds.buildDs1Pc=true compila pc/ (CMake proprio) e empacota libds1pc.so +
// libdxvk_android.so a partir de app/build/generated/ds1pc-jniLibs. Sem a flag o APK nao leva o DS1 PC.
// DXVK do DS1 PC: "1" = dxvk-native 1.9.2b (Vulkan 1.1, padrao), "2" = DXVK 2.7.1 (Vulkan 1.3 + maintenance5).
val dxvkVariant = (project.findProperty("ds.dxvk") as String?) ?: "1"
val buildDs1Pc = (project.findProperty("ds.buildDs1Pc") as String?) == "true" &&
    rootProject.file("pc/generated/dfd_gen_table.cpp").isFile
val ds1PcJniDir = layout.buildDirectory.dir("generated/ds1pc-jniLibs")

android {
    namespace = "com.dfdx047.bonfire"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.dfdx047.bonfire"
        minSdk = 30
        targetSdk = 35
        versionCode = 14
        versionName = "0.6.0"

        buildConfigField("boolean", "NATIVE_READY", (!uiOnly).toString())
        buildConfigField("boolean", "HAS_DS1", buildDs1.toString())
        buildConfigField("boolean", "HAS_DS2", buildDs2.toString())
        buildConfigField("boolean", "HAS_DS1_PC", buildDs1Pc.toString())
        // Versao Vulkan minima (formato VK_MAKE_API_VERSION) que o DXVK empacotado exige.
        buildConfigField("int", "DS1_PC_MIN_VULKAN", if (dxvkVariant == "2") "0x403000" else "0x401000")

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
                        "rexruntime", "rexgpu-xenos", "SDL3-shared", "souls_meta",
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
            if (buildDs1Pc) jniLibs.srcDir(ds1PcJniDir)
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
        // PcGameActivity: exportada so no debug (automacao via adb "am start"); no release fica privada.
        getByName("debug") {
            manifestPlaceholders["pcGameExported"] = "true"
        }
        getByName("release") {
            manifestPlaceholders["pcGameExported"] = "false"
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

// ---- DS1 PC: build nativo separado (pc/CMakeLists.txt + DXVK 2.7.1) ----
if (buildDs1Pc) {
    val pcBuildDir = rootProject.file("pc/build/android-arm64")
    // -Pds.dxvk=1 (padrao): dxvk-native 1.9.2b, Vulkan 1.1, roda em Mali sem maintenance5 (RG Cube) e no Mi A3.
    // -Pds.dxvk=2: DXVK 2.7.1, exige Vulkan 1.3 + VK_KHR_maintenance5.
    val dxvkPort = if (dxvkVariant == "2") "dxvk2_android" else "dxvk_android"
    val dxvkLib = rootProject.file(
        if (dxvkVariant == "2") "pc/build/dxvk2-mali/build/libdxvk_android.so" else "pc/build/dxvk1/build/libdxvk_android.so",
    )
    val buildDxvkAndroid = tasks.register<Exec>("buildDxvkAndroid") {
        description = "Compila libdxvk_android.so (pc/ports/$dxvkPort/build.sh)"
        onlyIf { !dxvkLib.isFile }
        workingDir = rootProject.projectDir
        environment("ANDROID_NDK", android.ndkDirectory.absolutePath)
        commandLine("bash", "pc/ports/$dxvkPort/build.sh")
    }
    val configureDs1Pc = tasks.register<Exec>("configureDs1PcNative") {
        dependsOn(buildDxvkAndroid)
        onlyIf { !File(pcBuildDir, "build.ninja").isFile }
        workingDir = rootProject.projectDir
        commandLine(
            cmakeDir?.let { "$it/bin/cmake" } ?: "cmake",
            "-S", "pc", "-B", pcBuildDir.absolutePath, "-G", "Ninja",
            "-DCMAKE_TOOLCHAIN_FILE=${android.ndkDirectory.absolutePath}/build/cmake/android.toolchain.cmake",
            "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-29", "-DANDROID_STL=c++_static",
            "-DCMAKE_BUILD_TYPE=Release",
        )
    }
    val buildDs1PcNative = tasks.register<Exec>("buildDs1PcNative") {
        dependsOn(configureDs1Pc)
        workingDir = rootProject.projectDir
        commandLine(
            cmakeDir?.let { "$it/bin/cmake" } ?: "cmake",
            "--build", pcBuildDir.absolutePath, "-j", Runtime.getRuntime().availableProcessors().toString(),
        )
    }
    val stripDs1PcLibs = tasks.register("stripDs1PcLibs") {
        dependsOn(buildDs1PcNative)
        val outDir = ds1PcJniDir.map { it.dir("arm64-v8a") }
        inputs.files(File(pcBuildDir, "libds1pc.so"), dxvkLib)
        outputs.dir(outDir)
        doLast {
            val strip = File(android.ndkDirectory, "toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip")
            val dst = outDir.get().asFile.apply { mkdirs() }
            for (src in listOf(File(pcBuildDir, "libds1pc.so"), dxvkLib)) {
                val p = ProcessBuilder(strip.absolutePath, "--strip-unneeded", "-o",
                    File(dst, src.name).absolutePath, src.absolutePath).inheritIO().start()
                check(p.waitFor() == 0) { "llvm-strip falhou para ${src.name}" }
            }
        }
    }
    tasks.named("preBuild") { dependsOn(stripDs1PcLibs) }
}
