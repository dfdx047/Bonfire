// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import com.dfdx047.bonfire.data.AppPaths
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.data.TomlLite
import java.io.File
import java.util.Locale

/**
 * Configuracoes do Dark Souls III no Bonfire (ds3_settings.toml), traduzidas a cada inicio para os arquivos que o runtime le
 * (Ds3Files: bbport.ini, ctrl-settings.sh, ctrl-live.state, bionic-local.sh). As chaves e variaveis sao as do
 * DS3 Recomp v0.2 (CtrlSettings.java e run-bionic.sh do release): "auto" deixa o run-bionic.sh decidir pela classe
 * da GPU, como no app original; o resto vence o preset do runtime. As tres variaveis que o ds3-recomp so liga no
 * Adreno 7xx (copy-dest, cluster cull "more", LOD cull) vao no bionic-local.sh, que o script le por ultimo.
 */
data class Ds3Config(
    /** Perfil aplicado por ultimo (Ds3Profile.id) ou "custom" depois de uma mudanca manual. */
    val profile: String = "custom",
    // ---- Imagem ----
    val scene: String = "auto",            // auto | 640x360 | 960x540 | 1280x720 | native  (ds3_scene_res)
    val upscaler: String = "auto",         // auto | off | sharpen | spatial | temporal     (ds3_upscaler)
    val gsr2Res: String = "auto",          // auto | full | fast | fastest                  (ctrl_gsr2_res)
    val sharpness: Float = 0.6f,           // 0..1                                          (sharpness)
    val fpsLimit: Int = 30,                // 30 | 40 | 60 | 0                              (fps_limit)
    val fpsUnlock: String = "auto",        // auto | 1 | 0                                  (ctrl_fps_unlock)
    val perfPreset: String = "auto",       // auto | low | medium | high                    (ctrl_perf_preset)
    val fillScreen: Boolean = false,       // ds3_fill_screen (+ aspect_ratio=auto)
    val aspect: String = "auto",           // auto | 16:9 | 16:10 | 4:3 | 21:9              (aspect_ratio)
    val vsync: Boolean = false,            // vsync
    // ---- Geometria ----
    val lodGen: Int = LOD_GEN_AUTO,        // -1 auto | 0 off | 1..3 (0,5 / 1 / 2 px)      (ctrl_lod_gen)
    val lodGenPx: Float = 1f,              // 0.25..4                                       (ctrl_lod_gen_px)
    val lodGenChars: Boolean = false,      // ctrl_lod_gen_chars
    val lodGenMb: String = "auto",         // auto | 16 | 32 | 64 | 128 | 256              (ctrl_lod_gen_mb)
    val lodCull: String = "auto",          // auto | 1 | 0   Bonfire: DS3_LOD_CULL
    val clusterCull: String = "auto",      // auto | 1 | 0   ctrl_cluster_cull
    val clusterCullMore: String = "auto",  // auto | 1 | 0   Bonfire: DS3_CLUSTER_CULL_MORE
    val copyDest: String = "auto",         // auto | 1 | 0   Bonfire: DS3_COPY_DEST_IMAGE
    val foliage: String = "auto",          // auto | full | reduced | off                   (ctrl_foliage)
    val modelLod: Int = 0,                 // 0 alto (do jogo) | 2 baixo | 3 minimo          (ctrl_lod)
    // ---- Qualidade (niveis do proprio jogo, 0..4; Q_ENV) ----
    val quality: List<Int> = Q_DEFAULT,
    val aaMode: String = "game",           // game | fxaa | off                             (ctrl_aa_mode)
    val motionBlur: Boolean = false,       // ctrl_motion_blur
    val objectBlur: Boolean = true,        // ctrl_object_blur
    val dynmask: String = "auto",          // auto | 1 | 0   ctrl_temporal_dynmask
    // ---- Sistema ----
    val memoryProfile: String = "auto",    // auto | low | standard | high                  (ctrl_memory_profile)
    val cpuTuning: String = "auto",        // auto | 1 | 0   ctrl_cpu_tuning
    val capLean: String = "auto",          // auto | 1 | 0   ctrl_cap_lean
    val textureQuality: String = "auto",   // auto | full | half | quarter                  (texture_quality)
    val turnipSysmem: String = "auto",     // auto | on | off                               (ds3_tu_debug)
    val driver: String = "auto",           // auto | system | mali | bonfire:<pasta>
    val language: Int = 1,                 // id de idioma do PS4                           (language)
    val gameSpeed: String = "realtime",    // realtime | fixed                              (DS3_GAME_SPEED)
    // ---- Bonfire ----
    val overlayLevel: Int = 0,             // 0 desligado | 1 FPS | 2 completo | 3 completo + sensores
    val useUpdate: Boolean = true,         // usa a atualizacao instalada ao lado do jogo (Ds3Overlay)
    val gameDir: String = "",              // pasta do dump (eboot.bin, sce_module/, dvdroot_ps4/)
) {
    fun q(index: Int): Int = quality.getOrElse(index) { Q_DEFAULT[index] }

    fun withQuality(index: Int, level: Int): Ds3Config =
        copy(quality = quality.toMutableList().also { it[index] = level.coerceIn(0, 4) }, profile = "custom")

    /** Anti-aliasing e o nivel do jogo juntos (CtrlSettings.setAaMode): Off e nivel 0; Game/FXAA precisam do passe. */
    fun withAaMode(mode: String): Ds3Config {
        val q = quality.toMutableList()
        if (mode == "off") q[Q_AA] = 0 else if (q[Q_AA] == 0) q[Q_AA] = Q_PS4[Q_AA]
        return copy(aaMode = mode, quality = q, profile = "custom")
    }

    /** O upscaler que vale (o "auto" resolvido pelo preset do runtime). */
    fun upscalerInEffect(device: Ds3Device = Ds3Device.get()): String =
        if (upscaler != "auto") upscaler else Ds3Profile.runtimePreset(presetInEffect(device)).upscaler

    fun sceneInEffect(device: Ds3Device = Ds3Device.get()): String =
        if (scene != "auto") scene else Ds3Profile.runtimePreset(presetInEffect(device)).scene

    fun presetInEffect(device: Ds3Device = Ds3Device.get()): String =
        if (perfPreset in setOf("low", "medium", "high")) perfPreset else device.runtimePresetAuto

    /** Portugues escolhido e o dump nao o tem (edicao europeia): vale a traducao do Bonfire, no lugar do ingles. */
    fun usesBundledTranslation(gameDir: File = File(this.gameDir)): Boolean =
        language == PORTUGUESE_BR && !Ds3Translation.hasOfficial(gameDir)

    /** O idioma que o jogo ve no console. */
    fun consoleLanguage(): Int = if (usesBundledTranslation()) ENGLISH else language

    fun lodGenPxText(): String = String.format(Locale.ROOT, "%.2f", lodGenPx)
    fun sharpnessText(): String = String.format(Locale.ROOT, "%.2f", sharpness)

    /** Diferencas que so valem no proximo inicio (o resto o jogo segue ao vivo pelo ctrl-live.state). */
    fun restartDiffers(o: Ds3Config): Boolean =
        scene != o.scene || fpsLimit != o.fpsLimit || fpsUnlock != o.fpsUnlock || perfPreset != o.perfPreset ||
            fillScreen != o.fillScreen || aspect != o.aspect || vsync != o.vsync ||
            (lodGen != 0 && o.lodGen == 0) || lodCull != o.lodCull ||
            clusterCull != o.clusterCull || clusterCullMore != o.clusterCullMore || copyDest != o.copyDest ||
            foliage != o.foliage || dynmask != o.dynmask || gsr2Res != o.gsr2Res || memoryProfile != o.memoryProfile ||
            cpuTuning != o.cpuTuning || capLean != o.capLean || textureQuality != o.textureQuality ||
            turnipSysmem != o.turnipSysmem || driver != o.driver || language != o.language || useUpdate != o.useUpdate || gameSpeed != o.gameSpeed ||
            (upscaler == "auto") != (o.upscaler == "auto")

    // ------------------------------------------------------------------ o que o runtime le

    /** As linhas do bbport.ini (run-bionic.sh e libbbgpu leem; a ultima linha de uma chave vence). */
    fun bbportIni(displayW: Int, displayH: Int): LinkedHashMap<String, String> {
        val m = LinkedHashMap<String, String>()
        m["upscaler"] = "gsr2"           // o upscaler do Bloodborne (nao vale para o DS3, que usa ds3_upscaler)
        m["preset"] = "3"
        // O DS3 desenha a tela e a UI no 1920x1080 do proprio jogo (o output_res e do Bloodborne); o SurfaceView escala.
        m["output_res"] = "1920x1080"
        m["aspect_ratio"] = if (fillScreen) "auto" else aspect
        m["display_size"] = "${maxOf(displayW, displayH)}x${minOf(displayW, displayH)}"
        m["live_resolution"] = "0"
        m["sharpen"] = "1"
        m["sharpness"] = sharpnessText()
        m["show_fps"] = "0"              // o contador do Bonfire e o overlay (Ds3PerfOverlay), sem custo de GPU
        m["skip_intro"] = "1"
        m["model_lod"] = "2"
        m["speed_floor"] = "20"
        m["frame_generation"] = "0"
        m["lsfg_multiplier"] = "0"
        m["vsync"] = if (vsync) "1" else "0"
        m["cheat_health"] = "0"
        m["cheat_items"] = "0"
        m["language"] = consoleLanguage().toString()
        m["gpu_driver"] = "auto"         // o Bonfire escolhe e passa em BB_GPU_DRIVER (Ds3Launcher)
        m["texture_quality"] = textureQuality
        m["game_service"] = "0"
        // DS3 (CtrlSettings.ini)
        m["fps_limit"] = fpsLimit.toString()
        m["ds3_scene_res"] = scene
        m["ctrl_fps_unlock"] = fpsUnlock
        m["ctrl_perf_preset"] = perfPreset
        m["ctrl_lod"] = modelLod.toString()
        m["ctrl_object_blur"] = if (objectBlur) "1" else "0"
        m["ctrl_motion_blur"] = if (motionBlur) "1" else "0"
        m["ds3_upscaler"] = upscaler
        for (k in Q_ENV.indices) m["ctrl_q_" + Q_ENV[k].lowercase(Locale.ROOT)] = q(k).toString()
        m["ctrl_lod_gen"] = if (lodGen == LOD_GEN_AUTO) "auto" else lodGen.toString()
        m["ctrl_lod_gen_px"] = lodGenPxText()
        m["ctrl_lod_gen_chars"] = if (lodGenChars) "1" else "0"
        m["ctrl_lod_gen_mb"] = lodGenMb
        m["ctrl_cluster_cull"] = clusterCull
        m["ctrl_temporal_dynmask"] = dynmask
        m["ctrl_gsr2_res"] = gsr2Res
        m["ctrl_cpu_tuning"] = cpuTuning
        m["ctrl_cap_lean"] = capLean
        m["ctrl_memory_profile"] = memoryProfile
        m["ctrl_aa_mode"] = aaMode
        m["ctrl_profile"] = "full"
        m["ctrl_foliage"] = foliage
        m["ds3_fill_screen"] = if (fillScreen) "1" else "0"
        m["ds3_tu_debug"] = when (turnipSysmem) { "on" -> "sysmem"; "off" -> "none"; else -> "" }
        return m
    }

    /** As escolhas de detalhe como variaveis (CtrlSettings.detailVars): o jogo as segue ao vivo (ctrl-live.state). */
    fun detailVars(device: Ds3Device = Ds3Device.get()): List<Pair<String, String>> {
        val v = ArrayList<Pair<String, String>>()
        if (modelLod == 2) v += "DS3_LOD_BIAS" to "1"
        if (modelLod == 3) v += "DS3_LOD_OVERRIDE" to "2"
        if (!objectBlur) v += "DS3_MOTION_BLUR_DIST_BIAS" to "-10000"
        v += "DS3_MOTION_BLUR" to if (motionBlur) "1" else "0"
        val up = upscalerInEffect(device)
        if (up == "spatial" || up == "temporal" || up == "sharpen") {
            v += "DS3_UPSCALER" to up
            v += "DS3_SHARPNESS" to sharpnessText()
        }
        if (lodGen == 0) v += "DS3_LOD_GEN" to "0"
        if (lodGen > 0) {
            v += "DS3_LOD_GEN" to "1"
            v += "DS3_LOD_GEN_PX" to lodGenPxText()
            v += "DS3_LOD_GEN_CHARACTERS" to if (lodGenChars) "1" else "0"
            if (lodGenMb != "auto") v += "DS3_LOD_GEN_MB" to lodGenMb
        }
        for (k in Q_ENV.indices) if (q(k) != Q_PS4[k] || k == Q_DOF) v += "DS3_Q_${Q_ENV[k]}" to q(k).toString()
        v += "DS3_AA_MODE" to aaMode
        return v
    }

    /** ctrl-settings.sh: o que o run-bionic.sh le antes do bionic-local.sh (CtrlSettings.writeLaunchFiles). */
    fun ctrlSettingsSh(liveFile: File, device: Ds3Device = Ds3Device.get()): String {
        val vars = ArrayList<Pair<String, String>>()
        if (fpsUnlock != "auto") vars += "DS3_FPS_UNLOCK" to fpsUnlock
        vars += detailVars(device)
        val sb = StringBuilder()
        sb.append("# Bonfire (Ds3Config.kt): escrito antes de cada inicio a partir do ds3.toml; o bionic-local.sh vence.\n")
        sb.append("export DS3_CTRL_LIVE=").append(quote(liveFile.absolutePath)).append('\n')
        for ((k, value) in vars) sb.append("export ").append(k).append('=').append(value).append('\n')
        val set = vars.joinToString(" ") { "${it.first}=${it.second}" }
        sb.append("DS3_CTRL_SET=").append(quote(set)).append('\n')
        sb.append("echo ").append(quote("CTRL (Bonfire): $set; cap $fpsLimit; scene $scene; preset $perfPreset (${presetInEffect(device)})")).append('\n')
        return sb.toString()
    }

    /** ctrl-live.state: as variaveis de detalhe, uma por linha, que o processo do jogo segue enquanto roda. */
    fun ctrlLive(device: Ds3Device = Ds3Device.get()): String {
        val sb = StringBuilder()
        for ((k, value) in detailVars(device)) sb.append(k).append('=').append(value).append('\n')
        if (lodGen == LOD_GEN_AUTO) {
            val p = Ds3Profile.runtimePreset(presetInEffect(device))
            if (p.lodGen) {
                sb.append("DS3_LOD_GEN=1\nDS3_LOD_GEN_PX=").append(p.lodGenPx).append('\n')
                sb.append("DS3_LOD_GEN_CHARACTERS=").append(if (p.lodGenChars) "1" else "0").append('\n')
            }
        }
        sb.append("DS3_HUD_HIDE=0\n")
        return sb.toString()
    }

    /** bionic-local.sh: o que o Bonfire forca por cima do script (lido por ultimo; vence presets e chaves). */
    fun bionicLocal(
        device: Ds3Device,
        maliLayerPath: String?,
        guestMemoryDir: String? = null,
        maliGuardDir: String? = null,
    ): String {
        val sb = StringBuilder("# Bonfire (Ds3Config.kt): reescrito a cada inicio. Valores aqui vencem o preset do runtime.\n")
        fun on(v: String, auto: Boolean) = if (v == "auto") auto else v == "1"
        val a8 = device.gpuClass == Ds3Device.GpuClass.ADRENO8
        val mali = device.gpuClass == Ds3Device.GpuClass.MALI
        // Os dois ganhos que o ds3-recomp so liga no Adreno 7xx: no 8xx medidos em reports/11 (-1 ms de GPU);
        // no Mali o cluster cull / hoist extra travam a GPU ao mover a camera, entao ficam desligados por padrao.
        if (on(copyDest, a8)) sb.append("export DS3_COPY_DEST_IMAGE=1\n")
        else if (copyDest == "0") sb.append("export DS3_COPY_DEST_IMAGE=0\n")
        if (mali && clusterCull == "auto") sb.append("export DS3_CLUSTER_CULL=0\n")
        if (on(clusterCullMore, a8)) sb.append("export DS3_CLUSTER_CULL_MORE=1\n")
        else if (clusterCullMore == "0") sb.append("export DS3_CLUSTER_CULL_MORE=0\n")
        if (on(lodCull, a8 && lodGen > 0)) sb.append("export DS3_LOD_CULL=1\n")
        if (gameSpeed == "fixed") sb.append("export DS3_GAME_SPEED=fixed\n")
        if (mali) {
            sb.append("export BONFIRE_MALI_MAX_ANISO=1\n")
            // Barreiras so para os estagios que leem de fato: sem elas a Mali espera os pixels do passe anterior antes de
            // comecar os vertices do seguinte (Poco X6 Pro, Cemiterio: 13,7 -> 15,2 FPS). ds3_env.txt ainda vence.
            sb.append("export DS3_NARROW_BARRIERS=\${DS3_NARROW_BARRIERS:-1}\n")
            // Trabalho adiantado so espera os pixels que ainda leem o que ele escreve (antes, todos, ~27 vezes por quadro).
            sb.append("export DS3_FRAGMENT_READS=\${DS3_FRAGMENT_READS:-1}\n")
            // Modelos distantes podem juntar vertices nas emendas de textura: 15,2 -> 17,8 FPS com a mesma folga de 3 px.
            // So galhos finos ao longe somem; com 5 px a textura do chao borrava.
            sb.append("export DS3_LOD_GEN_MODE=\${DS3_LOD_GEN_MODE:-permissive}\n")
            // A Mali processa todo o intervalo de vertices que o indice alcanca, usado ou nao: os modelos simplificados ganham
            // vertices proprios e seguidos. Ciclos da GPU por quadro no Cemiterio: 31,6 -> 27,0 milhoes, mesma imagem.
            sb.append("export DS3_LOD_COMPACT=\${DS3_LOD_COMPACT:-1}\n")
            // Copias no meio de um passe vao para antes dele em vez de parti-lo: 35 -> 13 passes reabertos por quadro,
            // 27,0 -> 25,4 milhoes de ciclos.
            sb.append("export DS3_HOIST_SEGMENT=\${DS3_HOIST_SEGMENT:-1}\n")
            // A interface alterna mascara e cor em ~45 passes de tela inteira: os desenhos dela ficam no mesmo passe.
            // 126 -> 41 milhoes de pixels e 21,8 -> 20,4 milhoes de ciclos por quadro, mesma imagem.
            sb.append("export DS3_PASS_JOIN=\${DS3_PASS_JOIN:-1}\n")
            // A fisica (Havok) presa nos nucleos lentos atrasava o quadro: a thread principal espera por ela. Solta, vale
            // qualquer nucleo: 25,6 -> 26,9 FPS no Poco X6 Pro. No RP5 (Adreno, limite na GPU) nao muda nada.
            sb.append("export BB_LITTLE_THREADS=\${BB_LITTLE_THREADS-FMOD,MOMain,Nexus}\n")
            // O Android regula o relogio pelo tempo de quadro que o jogo informa (ADPF). A medida antiga deixava de fora a espera
            // pelos ajudantes: ~10 ms de 33, o sistema via folga e a thread principal ficava em 2,0 GHz com teto de 2,8. Agora
            // vai o tempo real, com meta de 60% do quadro: 27,8 -> 29,4 FPS no Poco X6 Pro, igual apos 4 minutos.
            sb.append("export BB_ADPF_WORK=\${BB_ADPF_WORK:-pacer}\n")
            sb.append("export BB_ADPF_TARGET_PCT=\${BB_ADPF_TARGET_PCT:-60}\n")
            // O que fica atras do cenario nao e desenhado: desenho inteiro, cada bloco do mapa (pecas grandes divididas) e cada
            // copia de um objeto repetido. No Cemiterio sao 959 de 1853 copias e 289 blocos por quadro; 21,3 -> 24,6 FPS.
            // Mais dois niveis de modelo distante (ate 1 px) e a malha de 222 mil indices desenhada 9 vezes tambem entram.
            // Pede ~360 MB para as malhas, entao nao vale em aparelho com pouca memoria.
            if (!device.lowRam) {
                sb.append("export DS3_LOD_GEN_LEVELS=\${DS3_LOD_GEN_LEVELS:-5}\n")
                sb.append("export DS3_LOD_CHUNKS=\${DS3_LOD_CHUNKS:-9000}\n")
                sb.append("export DS3_LOD_GEN_MORE=\${DS3_LOD_GEN_MORE:-1}\n")
                if (lodGenMb == "auto") sb.append("export DS3_LOD_GEN_MB=\${DS3_LOD_GEN_MB:-500}\n")
                sb.append("export DS3_HIDDEN_SKIP=\${DS3_HIDDEN_SKIP:-1}\n")
                sb.append("export DS3_HIDDEN_PARTS=\${DS3_HIDDEN_PARTS:-1}\n")
            }
        }
        if (device.lowRam) {
            // tools/ds3/mia3_lowram.sh, medido no Mi A3 (reports/12): sem o arquivo as paginas do jogo so iam para a
            // zram, que enchia no carregamento do mundo.
            if (guestMemoryDir != null) sb.append("export BB_GUEST_MEMORY_DIR=").append(quote(guestMemoryDir)).append('\n')
            for ((k, v) in LOW_RAM_ENV) sb.append("export ").append(k).append('=').append(v).append('\n')
        }
        if (maliLayerPath != null) {
            // Camada Vulkan do Bonfire para Mali (tools/ds3/mali_layer): o runtime a carrega como driver direto e ela
            // chama o driver do sistema por baixo.
            sb.append("export BB_VULKAN_DRIVER=").append(quote(maliLayerPath)).append('\n')
            // D2 (issue #28): onde a camada anota o pipeline em compilacao, para o proximo inicio saber qual derrubou o driver.
            if (maliGuardDir != null) sb.append("export BONFIRE_MALI_GUARD_DIR=").append(quote(maliGuardDir)).append('\n')
        }
        return sb.toString()
    }

    fun save() {
        val m = linkedMapOf<String, Any>(
            "profile" to profile, "scene" to scene, "upscaler" to upscaler, "gsr2_res" to gsr2Res,
            "sharpness" to sharpness.toDouble(), "fps_limit" to fpsLimit, "fps_unlock" to fpsUnlock,
            "perf_preset" to perfPreset, "fill_screen" to fillScreen, "aspect" to aspect, "vsync" to vsync,
            "lod_gen" to lodGen, "lod_gen_px" to lodGenPx.toDouble(), "lod_gen_chars" to lodGenChars,
            "lod_gen_mb" to lodGenMb, "lod_cull" to lodCull, "cluster_cull" to clusterCull,
            "cluster_cull_more" to clusterCullMore, "copy_dest" to copyDest, "foliage" to foliage,
            "model_lod" to modelLod, "quality" to quality.joinToString(","), "aa_mode" to aaMode,
            "motion_blur" to motionBlur, "object_blur" to objectBlur, "dynmask" to dynmask,
            "memory_profile" to memoryProfile, "cpu_tuning" to cpuTuning, "cap_lean" to capLean,
            "texture_quality" to textureQuality, "turnip_sysmem" to turnipSysmem, "driver" to driver,
            "language" to language, "game_speed" to gameSpeed, "overlay_level" to overlayLevel, "use_update" to useUpdate, "game_dir" to gameDir,
            KEY_ENTRY_PROFILE to 1,
        )
        TomlLite.mergeWrite(file(), m)
    }

    companion object {
        /** Presente nos arquivos gravados depois que o perfil dos Adreno 610/618/619 passou a existir (0.6.3). */
        private const val KEY_ENTRY_PROFILE = "entry_profile"

        private val LOW_RAM_ENV = listOf(
            "BB_GC_BUDGET_MB" to 1024, "BB_STAGING_KEEP_MB" to 64, "BB_STAGING_KEEP_OTHER_MB" to 16,
            "BB_STAGING_RING_MAX_MB" to 128, "BB_STAGING_DEDICATED_MB" to 64, "BB_STAGING_CHUNK_MB" to 16,
            "BB_LOAD_UPLOAD_MB_PER_FRAME" to 32, "BB_LOAD_PACE_MB_S" to 64, "BB_LOAD_PACE_BURST_MB" to 64,
            "BB_VRAM_COPY_CAP_MB" to 128, "BB_HOT_PAGES_MB" to 64,
        )

        const val LOD_GEN_AUTO = -1
        val LOD_GEN_LEVEL_PX = floatArrayOf(0f, 0.5f, 1f, 2f)
        // Os niveis de qualidade do jogo (probe.c ds3_q_settings), os do PS4 e os padroes do port (DOF desligado).
        val Q_ENV = listOf("TEXFILTER", "AA", "SSAO", "DOF", "MOTIONBLUR", "SHADOW", "LIGHTING", "EFFECT", "DECAL",
            "REFLECTION", "WATER", "SHADER")
        val Q_PS4 = listOf(2, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3)
        val Q_DEFAULT = listOf(2, 3, 3, 0, 3, 3, 3, 3, 3, 3, 3, 3)
        const val Q_AA = 1
        const val Q_SSAO = 2
        const val Q_DOF = 3
        const val Q_SHADOW = 5
        const val Q_LIGHTING = 6
        const val Q_EFFECT = 7
        const val Q_REFLECTION = 9
        const val Q_WATER = 10
        const val Q_SHADER = 11
        const val ENGLISH = 1
        const val PORTUGUESE_BR = 17
        /** Idiomas com texto no DS3 (ids de idioma do PS4). O portugues e o do dump, quando ele o tem, ou o do Bonfire. */
        val LANGUAGES = listOf(ENGLISH to "English", PORTUGUESE_BR to "Português (BR)", 4 to "Deutsch", 2 to "Français", 5 to "Italiano", 3 to "Español",
            16 to "Polski", 8 to "Русский")

        /** Arquivo proprio (o ds3.toml fica com as chaves comuns do GameConfig: volume, vibracao etc.). */
        fun file(): File = File(AppPaths.appDir, "ds3_settings.toml")

        fun phoneLanguage(): Int = when (Locale.getDefault().language) {
            "pt" -> PORTUGUESE_BR; "de" -> 4; "fr" -> 2; "it" -> 5; "es" -> 3; "pl" -> 16; "ru" -> 8; else -> 1
        }

        fun load(): Ds3Config {
            val f = file()
            if (!f.isFile) return Ds3Profile.recommended().apply(Ds3Config(language = phoneLanguage()))
            val m = TomlLite.read(f)
            fun s(k: String, d: String) = m[k]?.ifBlank { d } ?: d
            fun i(k: String, d: Int) = m[k]?.toIntOrNull() ?: d
            fun fl(k: String, d: Float) = m[k]?.toFloatOrNull() ?: d
            fun b(k: String, d: Boolean) = m[k]?.toBooleanStrictOrNull() ?: d
            val q = m["quality"]?.split(',')?.mapNotNull { it.trim().toIntOrNull()?.coerceIn(0, 4) }
                ?.takeIf { it.size == Q_ENV.size } ?: Q_DEFAULT
            val loaded = Ds3Config(
                profile = s("profile", "custom"),
                scene = s("scene", "auto"), upscaler = s("upscaler", "auto"), gsr2Res = s("gsr2_res", "auto"),
                sharpness = fl("sharpness", 0.6f).coerceIn(0f, 1f), fpsLimit = i("fps_limit", 30),
                fpsUnlock = s("fps_unlock", "auto"), perfPreset = s("perf_preset", "auto"),
                fillScreen = b("fill_screen", false), aspect = s("aspect", "auto"), vsync = b("vsync", false),
                lodGen = i("lod_gen", LOD_GEN_AUTO).coerceIn(-1, 3), lodGenPx = fl("lod_gen_px", 1f).coerceIn(0.25f, 4f),
                lodGenChars = b("lod_gen_chars", false), lodGenMb = s("lod_gen_mb", "auto"),
                lodCull = s("lod_cull", "auto"), clusterCull = s("cluster_cull", "auto"),
                clusterCullMore = s("cluster_cull_more", "auto"), copyDest = s("copy_dest", "auto"),
                foliage = s("foliage", "auto"), modelLod = i("model_lod", 0).let { if (it == 2 || it == 3) it else 0 },
                quality = q, aaMode = s("aa_mode", "game"), motionBlur = b("motion_blur", false),
                objectBlur = b("object_blur", true), dynmask = s("dynmask", "auto"),
                memoryProfile = s("memory_profile", "auto"), cpuTuning = s("cpu_tuning", "auto"),
                capLean = s("cap_lean", "auto"), textureQuality = s("texture_quality", "auto"),
                turnipSysmem = s("turnip_sysmem", "auto"), driver = s("driver", "auto"),
                language = i("language", phoneLanguage()), gameSpeed = s("game_speed", "realtime"),
                overlayLevel = i("overlay_level", 0).coerceIn(0, 3), useUpdate = b("use_update", true), gameDir = m["game_dir"] ?: "",
            )
            if (loaded.profile == Ds3Profile.MALI_LOW.id &&
                loaded.upscaler == "auto" &&
                loaded.aaMode == "game" &&
                loaded.foliage == "auto" &&
                loaded.textureQuality == "auto" &&
                loaded.quality == Q_DEFAULT
            ) {
                return Ds3Profile.MALI_LOW.apply(loaded)
            }
            // Ate a 0.6.2 estes aparelhos recebiam o "baixo" com GSR 2. Troca uma vez; quem escolher o "baixo" depois fica.
            if (loaded.profile == Ds3Profile.LOW.id && !m.containsKey(KEY_ENTRY_PROFILE) &&
                Ds3Profile.recommended() == Ds3Profile.ENTRY
            ) {
                return Ds3Profile.ENTRY.apply(loaded)
            }
            return loaded
        }

        private fun quote(text: String) = "'" + text.replace("'", "'\\''") + "'"
    }
}

/**
 * Perfis graficos do DS3 por classe de aparelho (o mesmo papel do GraphicsPreset dos outros jogos). Valores medidos:
 * Adreno 8xx = reports/11 (1080p60 no Odin 3); 7xx = "medium" do ds3-recomp 0480; 6xx = "low"; 610/618/619 = "low"
 * sem upscaler e com a qualidade do tools/ds3/mia3_lowram.sh; Mali = "low" com a camada Mali do Bonfire.
 */
enum class Ds3Profile(val id: String) {
    A8_1080P60("a8_1080p60"),
    HIGH("high"),
    MEDIUM("medium"),
    LOW("low"),
    ENTRY("a6_entry"),
    MALI_LOW("mali_low");

    fun apply(base: Ds3Config): Ds3Config {
        val keep = base.copy(
            perfPreset = "auto", scene = "auto", upscaler = "auto", gsr2Res = "auto", fpsUnlock = "auto",
            lodGen = Ds3Config.LOD_GEN_AUTO, lodGenPx = 1f, lodGenChars = false, lodGenMb = "auto", lodCull = "auto",
            clusterCull = "auto", clusterCullMore = "auto", copyDest = "auto", foliage = "auto", modelLod = 0,
            quality = Ds3Config.Q_DEFAULT, aaMode = "game", motionBlur = false, objectBlur = true, sharpness = 0.6f,
            profile = id,
        )
        return when (this) {
            // reports/11: cena 960x540 + GSR 2 cheio, 60 FPS com unlock, copy-dest + cluster cull "more",
            // LOD gen 2 px com personagens (256 MB) sob o cluster cull. 16,7 ms medianos no Odin 3.
            A8_1080P60 -> keep.copy(
                perfPreset = "high", scene = "960x540", upscaler = "temporal", gsr2Res = "full",
                fpsLimit = 60, fpsUnlock = "1", copyDest = "1", clusterCullMore = "1",
                lodGen = 3, lodGenPx = 2f, lodGenChars = true, lodGenMb = "256", lodCull = "1",
            )
            HIGH -> keep.copy(perfPreset = "high", fpsLimit = 30, fpsUnlock = "0")
            MEDIUM -> keep.copy(
                perfPreset = "medium", fpsLimit = 30, fpsUnlock = "0",
                quality = Ds3Config.Q_DEFAULT.toMutableList().also { it[Ds3Config.Q_SSAO] = 1; it[Ds3Config.Q_REFLECTION] = 1 },
            )
            LOW -> keep.copy(perfPreset = "low", fpsLimit = 30, fpsUnlock = "0")
            // Q_ENV: TEXFILTER, AA, SSAO, DOF, MOTIONBLUR, SHADOW, LIGHTING, EFFECT, DECAL, REFLECTION, WATER, SHADER.
            ENTRY -> keep.copy(
                perfPreset = "low", scene = "640x360", upscaler = "off", fpsLimit = 30, fpsUnlock = "0",
                textureQuality = "quarter",
                quality = listOf(2, 3, 0, 0, 3, 1, 1, 1, 1, 0, 1, 1),
            )
            MALI_LOW -> keep.copy(
                perfPreset = "low", fpsLimit = 30, fpsUnlock = "0", driver = "auto",
                upscaler = "sharpen", aaMode = "off", foliage = "off", modelLod = 3,
                textureQuality = "quarter",
                quality = listOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0),
            )
        }
    }

    /** Valores do preset do runtime (ds3_preset_values do run-bionic.sh 0480), para mostrar o que o "auto" faz. */
    data class RuntimePreset(
        val scene: String, val upscaler: String, val gsr2: String, val lodGen: Boolean,
        val lodGenPx: String, val lodGenChars: Boolean, val unlock: Boolean,
    )

    companion object {
        fun byId(id: String): Ds3Profile? = entries.firstOrNull { it.id == id }

        fun forDevice(d: Ds3Device = Ds3Device.get()): Ds3Profile = when (d.gpuClass) {
            Ds3Device.GpuClass.ADRENO8 -> A8_1080P60
            Ds3Device.GpuClass.ADRENO7 -> if (d.adreno <= 722) LOW else MEDIUM
            Ds3Device.GpuClass.ADRENO6 -> if (d.entryAdreno) ENTRY else LOW
            Ds3Device.GpuClass.MALI -> MALI_LOW
            Ds3Device.GpuClass.OTHER -> LOW
        }

        fun recommended(): Ds3Profile = forDevice()

        fun runtimePreset(name: String): RuntimePreset = when (name) {
            "low" -> RuntimePreset("640x360", "temporal", "fast", true, "3.00", true, false)
            "medium" -> RuntimePreset("960x540", "temporal", "fast", false, "", false, false)
            "high" -> RuntimePreset("1280x720", "temporal", "full", false, "", false, false)
            else -> RuntimePreset("native", "off", "full", false, "", false, false)
        }
    }
}
