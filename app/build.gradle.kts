// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

import java.util.Properties
import java.util.zip.ZipFile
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

val isReleaseTask = gradle.startParameter.taskNames.any {
    it.contains("Release", ignoreCase = true) &&
        !it.contains("Test", ignoreCase = true) &&
        !it.contains("verifyReleaseEngines", ignoreCase = true)
}
val hasNativeReady = rootProject.file("external/rexglue-sdk/CMakeLists.txt").isFile &&
    (rootProject.file("generated/ds1/sources.cmake").isFile || rootProject.file("generated/ds2/sources.cmake").isFile)
val uiOnly = when (project.findProperty("ds.uiOnly") as String?) {
    "true" -> {
        check(!isReleaseTask) { "PROIBIDO compilar Release com -Pds.uiOnly=true: todo APK Release deve empacotar todos os motores." }
        true
    }
    "false" -> false
    else -> !hasNativeReady
}
// Direct3D nativo nos dois jogos de Xbox 360, em estudo (cmake/renut.cmake). Leva shaders traduzidos do jogo.
val withRenut = project.findProperty("ds.renut") == "true"
val ds1Sources = rootProject.file("generated/ds1/sources.cmake")
val ds2Sources = rootProject.file("generated/ds2/sources.cmake")
val ds1PcSources = rootProject.file("pc/generated/dfd_gen_table.cpp")
val ds3Runtime = rootProject.file("external/ds3_src/bb-full/out/bionic/bin/bb-probe")
val ds3MaliLayer = rootProject.file("build/lab/ds3/mali/layer/libVkLayer_bonfire_mali.so")
val ds3AotDir = rootProject.file((project.findProperty("ds.ds3AotDir") as String?) ?: "build/lab/ds3/aot100-r1")
val ds3AotSo = File(ds3AotDir, "libbbaot.so")
val ds3AotJson = File(ds3AotDir, "libbbaot.json")
val ds3Aot103Dir = rootProject.file((project.findProperty("ds.ds3Aot103Dir") as String?) ?: "build/lab/ds3/aot103-r1")

val buildDs1 = !uiOnly && (project.findProperty("ds.buildDs1") as String?) != "false" && ds1Sources.isFile
// Em Release, todos os motores (DS1, DS2, DS1 PC + DXVK e DS3 + Mali layer) sao obrigatorios por padrao.
val buildDs2 = !uiOnly && when (project.findProperty("ds.buildDs2") as String?) {
    "true" -> true
    "false" -> false
    else -> isReleaseTask
} && ds2Sources.isFile
val march = (project.findProperty("ds.march") as String?) ?: "armv8-a"
// DS1 PC (DFDRecomp + DXVK): em Release entra automaticamente; em debug use -Pds.buildDs1Pc=true.
// DXVK do DS1 PC: "auto" (padrao) empacota os dois e o runtime escolhe no boot (2.7.1 com Vulkan 1.3 +
// VK_KHR_maintenance5, senao 1.9.2b); "1" = so dxvk-native 1.9.2b (Vulkan 1.1); "2" = so DXVK 2.7.1.
val dxvkVariant = (project.findProperty("ds.dxvk") as String?) ?: "auto"
val buildDs1Pc = !uiOnly && when (project.findProperty("ds.buildDs1Pc") as String?) {
    "true" -> true
    "false" -> false
    else -> isReleaseTask
} && ds1PcSources.isFile
val ds1PcJniDir = layout.buildDirectory.dir("generated/ds1pc-jniLibs")
// DS3 (DS3 Recomp sobre Bloodborne-Android, runtime proprio em external/ds3_src/bb-full): "auto" (padrao) empacota
// o runtime quando out/bionic existe; em Release e OBRIGATORIO (nunca pode ficar fora silenciosamente).
val buildDs3 = when ((project.findProperty("ds.buildDs3") as String?) ?: (if (isReleaseTask) "true" else "auto")) {
    "true" -> true.also { check(ds3Runtime.isFile) { "runtime do DS3 ausente: $ds3Runtime" } }
    "false" -> {
        check(!isReleaseTask) { "PROIBIDO desativar DS3 (-Pds.buildDs3=false) em build Release." }
        false
    }
    else -> ds3Runtime.isFile
}
val ds3JniDir = layout.buildDirectory.dir("generated/ds3-jniLibs")
val ds3AssetsDir = layout.buildDirectory.dir("generated/ds3-assets")

if (isReleaseTask) {
    check(!withRenut) { "Release nao pode levar ds.renut: os shaders traduzidos sao dados do jogo." }
    check(buildDs1) { "Release exige DS1 Xbox (generated/ds1/sources.cmake ausente ou desativado)." }
    check(buildDs2) { "Release exige DS2 Xbox (generated/ds2/sources.cmake ausente ou desativado)." }
    check(buildDs1Pc) { "Release exige DS1 PC (pc/generated/dfd_gen_table.cpp ausente ou desativado)." }
    check(buildDs3) { "Release exige runtime do DS3 ($ds3Runtime ausente ou desativado)." }
    check(ds3MaliLayer.isFile) { "Release exige camada Vulkan Mali ($ds3MaliLayer ausente)." }
    check(ds3AotSo.isFile && ds3AotJson.isFile) { "Release exige AOT do DS3 ($ds3AotSo e $ds3AotJson ausentes)." }
    check(dxvkVariant == "auto") { "Release exige ambos os DXVK (dxvkVariant=auto, atual=$dxvkVariant)." }
}

android {
    namespace = "com.dfdx047.bonfire"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.dfdx047.bonfire"
        minSdk = 30
        targetSdk = 35
        versionCode = 17
        versionName = "0.6.3"

        buildConfigField("boolean", "NATIVE_READY", (!uiOnly).toString())
        buildConfigField("boolean", "HAS_DS1", buildDs1.toString())
        buildConfigField("boolean", "HAS_DS2", buildDs2.toString())
        buildConfigField("boolean", "HAS_DS1_PC", buildDs1Pc.toString())
        buildConfigField("boolean", "HAS_DS3", buildDs3.toString())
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
                    if (withRenut) arguments += "-DDS_RENUT=ON"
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
            if (buildDs3) {
                jniLibs.srcDir(ds3JniDir)
                assets.srcDir("src/ds3/assets")
                assets.srcDir(ds3AssetsDir)
            }
            // Classes Java do SDL3 (SDLActivity) sempre compiladas quando o SDK existe
            if (rootProject.file("external/rexglue-sdk/thirdparty/sdl3/android-project/app/src/main/java").isDirectory) {
                java.srcDir("../external/rexglue-sdk/thirdparty/sdl3/android-project/app/src/main/java")
            }
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Preserva libbbaot.so intacto (tamanho/SHA-256 exatos do libbbaot.json e tabela AOT).
            keepDebugSymbols += listOf("**/libbbaot.so", "**/libbbaot103.so")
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
    implementation(project(":stationz-cloud"))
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
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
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
    // dxvk-native 1.9.2b (Vulkan 1.1) roda em Mali sem maintenance5 (RG Cube) e no Mi A3; o DXVK 2.7.1 exige
    // Vulkan 1.3 + VK_KHR_maintenance5. No APK: libdxvk_android.so (1.9.2b) e libdxvk2_android.so (2.7.1).
    val dxvk1Lib = rootProject.file("pc/build/dxvk1/build/libdxvk_android.so")
    val dxvk2Lib = rootProject.file("pc/build/dxvk2-mali/build/libdxvk_android.so")
    // (lib compilada, nome no APK)
    val dxvkLibs = buildList {
        if (dxvkVariant != "2") add(dxvk1Lib to "libdxvk_android.so")
        if (dxvkVariant != "1") add(dxvk2Lib to (if (dxvkVariant == "2") "libdxvk_android.so" else "libdxvk2_android.so"))
    }
    val buildDxvk1 = tasks.register<Exec>("buildDxvkAndroid") {
        description = "Compila o dxvk-native 1.9.2b (pc/ports/dxvk_android/build.sh)"
        onlyIf { dxvkVariant != "2" && !dxvk1Lib.isFile }
        workingDir = rootProject.projectDir
        environment("ANDROID_NDK", android.ndkDirectory.absolutePath)
        commandLine("bash", "pc/ports/dxvk_android/build.sh")
    }
    val buildDxvk2 = tasks.register<Exec>("buildDxvk2Android") {
        description = "Compila o DXVK 2.7.1 (pc/ports/dxvk2_android/build.sh)"
        onlyIf { dxvkVariant != "1" && !dxvk2Lib.isFile }
        workingDir = rootProject.projectDir
        environment("ANDROID_NDK", android.ndkDirectory.absolutePath)
        commandLine("bash", "pc/ports/dxvk2_android/build.sh")
    }
    val configureDs1Pc = tasks.register<Exec>("configureDs1PcNative") {
        dependsOn(buildDxvk1, buildDxvk2)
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
        inputs.files(listOf(File(pcBuildDir, "libds1pc.so")) + dxvkLibs.map { it.first })
        inputs.property("dxvkVariant", dxvkVariant)
        outputs.dir(outDir)
        doLast {
            val strip = File(android.ndkDirectory, "toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip")
            val dst = outDir.get().asFile.apply { deleteRecursively(); mkdirs() }
            for ((src, name) in listOf(File(pcBuildDir, "libds1pc.so") to "libds1pc.so") + dxvkLibs) {
                val p = ProcessBuilder(strip.absolutePath, "--strip-unneeded", "-o",
                    File(dst, name).absolutePath, src.absolutePath).inheritIO().start()
                check(p.waitFor() == 0) { "llvm-strip falhou para $name" }
            }
        }
    }
    tasks.named("preBuild") { dependsOn(stripDs1PcLibs) }
    tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach {
        dependsOn(stripDs1PcLibs)
    }
}

if (buildDs3) {
    val packageDs3Runtime = tasks.register<Exec>("packageDs3Runtime") {
        val bionic = rootProject.file("external/ds3_src/bb-full/out/bionic")
        val mali = ds3MaliLayer
        inputs.files(
            File(bionic, "bin/bb-probe"), File(bionic, "bin/bb-prepare"), File(bionic, "bin/ps4-pkg-tool"),
            File(bionic, "lib/libbbgpu.so"), File(bionic, "lib/libbbcpu.so"), File(bionic, "lib/libc++_shared.so"),
            rootProject.file("tools/ds3/package_runtime.sh"), rootProject.file("tools/ds3/elf_rename_needed.py"),
        )
        inputs.dir("src/ds3/bbpresent")
        if (mali.isFile) inputs.file(mali)
        if (ds3AotSo.isFile) inputs.file(ds3AotSo)
        if (ds3AotJson.isFile) inputs.file(ds3AotJson)
        inputs.files(listOf("libbbaot.so", "libbbaot.json").map { File(ds3Aot103Dir, it) }.filter { it.isFile })
        outputs.dir(ds3JniDir)
        outputs.dir(ds3AssetsDir)
        environment("NDK", android.ndkDirectory.absolutePath)
        environment("OUT", ds3JniDir.get().asFile.absolutePath)
        environment("ASSETS_OUT", ds3AssetsDir.get().asFile.absolutePath)
        environment("BONFIRE_DS3_AOT_DIR", ds3AotDir.absolutePath)
        environment("BONFIRE_DS3_AOT103_DIR", ds3Aot103Dir.absolutePath)
        environment("TMPDIR", rootProject.file("build/tmp").absolutePath)
        environment("BONFIRE_REQUIRE_MALI_LAYER", if (isReleaseTask) "1" else "0")
        environment("BONFIRE_REQUIRE_DS3_AOT", if (isReleaseTask) "1" else "0")
        commandLine("bash", rootProject.file("tools/ds3/package_runtime.sh").absolutePath)
    }
    tasks.named("preBuild") { dependsOn(packageDs3Runtime) }
    tasks.matching {
        (it.name.startsWith("merge") && (it.name.endsWith("JniLibFolders") || it.name.endsWith("Assets")))
    }.configureEach {
        dependsOn(packageDs3Runtime)
    }
}

// ---- Trava obrigatoria pos-assembleRelease: verifica todos os motores no APK Release ----
val verifyReleaseEngines = tasks.register("verifyReleaseEngines") {
    group = "verification"
    description = "Audita o APK Release garantindo que todos os motores (DS1, DS2, DS1 PC + DXVK, DS3 + Mali) estao empacotados."
    val apkProvider = layout.buildDirectory.file("outputs/apk/release/app-release.apk")
    doLast {
        val apk = apkProvider.get().asFile
        if (!apk.isFile) {
            throw GradleException("verifyReleaseEngines: APK Release nao encontrado em ${apk.absolutePath}")
        }
        val requiredLibs = listOf(
            // DS1 + DS2 Xbox 360 (ReXGlue + SDL3)
            "lib/arm64-v8a/libgame_ds1.so",
            "lib/arm64-v8a/libgame_ds2.so",
            "lib/arm64-v8a/librexruntime.so",
            "lib/arm64-v8a/librexgpu-xenos.so",
            "lib/arm64-v8a/libSDL3.so",
            "lib/arm64-v8a/libsouls_meta.so",
            "lib/arm64-v8a/libc++_shared.so",
            // DS1 PC (DFDRecomp + DXVK 1.9.2b e 2.7.1)
            "lib/arm64-v8a/libds1pc.so",
            "lib/arm64-v8a/libdxvk_android.so",
            "lib/arm64-v8a/libdxvk2_android.so",
            // DS3 (PS4 runtime completo + AOT embutido + extrator PKG + libc++ NDK r29 + camada Mali)
            "lib/arm64-v8a/libbbaot.so",
            "lib/arm64-v8a/libbbaot103.so",
            "lib/arm64-v8a/libpkgtool.so",
            "lib/arm64-v8a/libbbprobe.so",
            "lib/arm64-v8a/libbbprepare.so",
            "lib/arm64-v8a/libbbgpu.so",
            "lib/arm64-v8a/libbbcpu.so",
            "lib/arm64-v8a/libbbpresent.so",
            "lib/arm64-v8a/libc++_bbrt.so",
            "lib/arm64-v8a/libVkLayer_bonfire_mali.so",
        )
        val requiredAssets = listOf(
            "assets/ds3/libbbaot.json",
            "assets/ds3/libbbaot103.json",
            "assets/ds3/ptbr.bin",
            "assets/ds3/run-bionic.sh",
            "assets/ds3/bbport.default.ini",
            "assets/ds3/drivers/Turnip_Gen8_V39_Patched.zip",
            "assets/ds3/drivers/Turnip_v27.0.0-R3.zip",
            // X10: sem elas o jogo abre, mas os objetos aparecem tarde na primeira vez.
            "assets/shader_seed/ds1.bin",
            "assets/shader_seed/ds2.bin",
        )
        val missing = mutableListOf<String>()
        ZipFile(apk).use { zip ->
            for (entryName in requiredLibs + requiredAssets) {
                val entry = zip.getEntry(entryName)
                if (entry == null || entry.size <= 0L) {
                    missing += entryName
                }
            }
        }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "verifyReleaseEngines FALHOU! APK Release incompleto (${apk.name}). Entradas ausentes ou vazias:\n" +
                    missing.joinToString("\n") { "  - $it" }
            )
        }
        logger.lifecycle(
            "verifyReleaseEngines OK: ${requiredLibs.size} libs arm64-v8a + ${requiredAssets.size} assets confirmados em ${apk.name} (${apk.length() / (1024 * 1024)} MB)."
        )
    }
}

tasks.matching { it.name == "assembleRelease" }.configureEach {
    finalizedBy(verifyReleaseEngines)
}
