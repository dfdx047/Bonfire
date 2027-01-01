// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import androidx.appcompat.app.AppCompatDelegate
import com.dfdx047.bonfire.drivers.DriverRepository
import com.dfdx047.bonfire.drivers.TurnipSupport
import java.io.File
import java.util.Locale

// O renderizador Xenos so multiplica 720p por inteiros (2x = 1440p, 3x = 4K); abaixo de 720p usa
// draw_resolution_percent (360p = 50%, 540p = 75%). 1080p (1,5x) nao existe no Xenos; no DS2 sai do
// proprio jogo em 960x540 desenhado a 2x: ds2_render_height (src/ds2_render_size.cpp) no DS2 e
// ds1_render_height (src/ds1_render_size.cpp, saida 960x540 e cena 768x540) no DS1.
enum class InternalResolution(
    val label: String,
    val scale: Int,
    val percent: Int,
    /** Altura da tela do proprio jogo (ds2_render_height); 0 = os 720 do console. */
    val guestHeight: Int = 0,
) {
    P360("360p", 1, 50),
    P540("540p", 1, 75),
    P720("720p", 1, 100),
    P1080("1080p", 2, 100, guestHeight = 540),
    P1440("1440p", 2, 100),
    P2160("4K", 3, 100);

    val pixelFactor: Double
        get() = (scale * (if (guestHeight > 0) guestHeight / 720.0 else percent / 100.0)).let { it * it }

    /** Esta resolucao existe para o jogo? (1080p so no DS2, que tem o hook de tamanho de tela.) */
    fun availableFor(game: SoulsGame?): Boolean = guestHeight == 0 || game == SoulsGame.DS2 || game == SoulsGame.DS1

    /** A resolucao que o jogo de fato usa (1080p vira 720p onde nao existe). */
    fun forGame(game: SoulsGame?): InternalResolution = if (availableFor(game)) this else P720

    companion object {
        fun optionsFor(game: SoulsGame?): List<InternalResolution> = entries.filter { it.availableFor(game) }

        fun from(scale: Int, percent: Int, guestHeight: Int = 0): InternalResolution = when {
            scale >= 3 -> P2160
            scale == 2 && guestHeight == 540 -> P1080
            scale == 2 -> P1440
            percent <= 60 -> P360
            percent <= 85 -> P540
            else -> P720
        }
    }
}

/**
 * Qualidade do ZeroFG. Cada preset fixa o modo do ZeroFG (`value`), a altura de trabalho do fluxo optico
 * (`maxHeight`) e a qualidade da interpolacao de reserva usada em Vulkan < 1.3 (`fallbackQuality`, 0..2).
 */
enum class FrameGenMode(val value: String, val maxHeight: Int, val fallbackQuality: Int) {
    OFF("off", 1080, 1),
    PERFORMANCE("reallyzero", 720, 1),
    BALANCED("reallyzero", 1080, 1),
    QUALITY("zero", 1080, 2);

    companion object {
        /** Le o preset do toml; os nomes antigos (reallyzero/zero com 1080) viram Equilibrado/Qualidade. */
        fun from(raw: String, maxHeight: Int = 1080): FrameGenMode = when (raw.lowercase()) {
            "reallyzero" -> if (maxHeight in 1..720) PERFORMANCE else BALANCED
            "zero" -> QUALITY
            else -> OFF
        }
    }
}

enum class GraphicsPreset { MINIMUM, LIGHT, BALANCED, HIGH, ULTRA }

enum class GameLanguage(val xboxId: Int) {
    AUTO(0),
    ENGLISH(1),
    JAPANESE(2),
    GERMAN(3),
    FRENCH(4),
    SPANISH(5),
    ITALIAN(6),
    PORTUGUESE(9),
    POLISH(11),
    RUSSIAN(12);

    companion object {
        fun fromXboxId(id: Int?): GameLanguage = entries.firstOrNull { it.xboxId == id } ?: AUTO
    }
}

/**
 * Opcoes de runtime de Dark Souls 1 ou Dark Souls II gravadas em ds1.toml / ds2.toml
 * (lidas por rex::cvar::LoadConfig). Mantem paridade com os ports de Xbox 360 (Zandatsu / Dragon Fury).
 */
data class GameConfig(
    val resolution: InternalResolution = InternalResolution.P720,
    // Resolucao dinamica (DRS): de 360p ate a resolucao escolhida, pelo tempo de GPU contra o
    // alvo de FPS (o FPS base, antes do ZeroFG). So em 1x (360p, 540p, 720p).
    val dynamicResolution: Boolean = false,
    val presentEffect: String = "cas",          // bilinear | cas | fsr
    val fsrQuality: String = "auto",
    val fsrSharpness: Double = 0.2,             // 0..2 (menor = mais nitido)
    val casSharpness: Double = 0.2,             // 0..1
    val fxaa: String = "none",                  // none | fxaa | fxaa_extreme
    val anisotropic: Int = -1,                  // -1 (jogo), 1..5 (1x..16x)
    val frameRate: Int = 30,                    // 30 | 60 | 0 (DS1 sempre 30)
    val frameGen: FrameGenMode = FrameGenMode.OFF, // ZeroFG v1.1.0: desligado ou preset de qualidade
    val frameGenMultiplier: Int = 2,            // 2 (30->60) | 4 (30->120; tela de 120 Hz)
    val showFps: Boolean = false,
    val fpsDetail: String = "full",             // simple | full
    val aspect: String = "original",            // original | stretch
    val volume: Int = 100,                      // 0..100
    val vibration: Boolean = true,
    val deadzone: Double = 0.05,                // 0..0.5
    val gameLanguage: GameLanguage = GameLanguage.AUTO,
    val ptbrPackEnabled: Boolean = false,
    // Depuracao e otimizacoes GPU Xenos
    val verboseLog: Boolean = false,
    val perfLogging: Boolean = false,
    val safeGpu: Boolean = false,
    val directResolve: Int = 1,
    val directResolveFast: Boolean = true,
    val rtDirect: Boolean = true,
    val specShaders: Boolean = true,
    val clearTo1x: Boolean = true,
    val intoTexture: Boolean = false,
    val postLite: Boolean = false,
    // Configuracoes graficas especificas da versao PC (sincronizadas bidirecionalmente com DarkSouls.ini)
    val pcWidth: Int = 1280,
    val pcHeight: Int = 720,
    val pcUnlockFps: Boolean = true,
    val pcFpsCap: Int = 60,
    val pcAntialiasing: Boolean = false,
    val pcMotionBlur: Boolean = false,
    val pcVsync: Boolean = false,
    val pcDxvkFrameGen: Boolean = false,
    val pcDxvkFp16: Boolean = false,
    val pcDebugLog: Boolean = false,
) {
    val fpsLevel: Int get() = if (!showFps) 0 else if (fpsDetail == "simple") 1 else 2

    fun withFpsLevel(level: Int): GameConfig =
        copy(showFps = level > 0, fpsDetail = if (level == 1) "simple" else "full")

    fun matchingPreset(): GraphicsPreset? = GraphicsPreset.entries.firstOrNull { p ->
        val ref = withPreset(p)
        resolution == ref.resolution &&
            frameRate == ref.frameRate &&
            frameGen == ref.frameGen &&
            presentEffect == ref.presentEffect &&
            fxaa == ref.fxaa &&
            anisotropic == ref.anisotropic
    }

    fun withPreset(p: GraphicsPreset): GameConfig = when (p) {
        GraphicsPreset.MINIMUM -> copy(
            resolution = InternalResolution.P360,
            frameRate = 30,
            frameGen = FrameGenMode.OFF,
            presentEffect = "bilinear",
            casSharpness = 0.25,
            fxaa = "none",
            anisotropic = 0,
        )
        GraphicsPreset.LIGHT -> copy(
            resolution = InternalResolution.P540,
            frameRate = 30,
            frameGen = FrameGenMode.OFF,
            presentEffect = "cas",
            casSharpness = 0.25,
            fxaa = "none",
            anisotropic = -1,
        )
        GraphicsPreset.BALANCED -> copy(
            resolution = InternalResolution.P720,
            frameRate = 30,
            frameGen = FrameGenMode.OFF,
            presentEffect = "cas",
            casSharpness = 0.2,
            fxaa = "none",
            anisotropic = 2,
        )
        GraphicsPreset.HIGH -> copy(
            resolution = InternalResolution.P720,
            frameRate = 30,
            frameGen = FrameGenMode.OFF,
            presentEffect = "fsr",
            fsrSharpness = 0.2,
            fxaa = "none",
            anisotropic = 3,
        )
        GraphicsPreset.ULTRA -> copy(
            resolution = InternalResolution.P1440,
            frameRate = 30,
            frameGen = FrameGenMode.OFF,
            presentEffect = "fsr",
            fsrSharpness = 0.15,
            fxaa = "fxaa",
            anisotropic = 4,
        )
    }

    private fun overlayLanguage(): String {
        val lang = AppCompatDelegate.getApplicationLocales()[0]?.language ?: Locale.getDefault().language
        return if (lang == "pt" || lang == "es") lang else "en"
    }

    private fun resolvedXboxLanguageId(game: SoulsGame): Int {
        // A traducao PT-BR embutida/pack do DS1 Xbox substitui /msg/ENGLISH/: forca English (1)
        // quando PT-BR esta ativo com idioma Auto ou Portugues para o jogo carregar os textos PT-BR.
        if (game == SoulsGame.DS1 && ptbrPackEnabled &&
            (gameLanguage == GameLanguage.AUTO || gameLanguage == GameLanguage.PORTUGUESE)
        ) {
            return GameLanguage.ENGLISH.xboxId
        }
        if (gameLanguage != GameLanguage.AUTO) return gameLanguage.xboxId
        return when (overlayLanguage()) {
            "pt" -> 9
            "es" -> 5
            else -> 1
        }
    }

    /**
     * Dark Souls PC: cada quadro espera a vez na fila da tela (FIFO). Sem a fila (MAILBOX) o quadro novo descarta o que
     * ainda esperava; com a GPU no limite o Mi A3 desenhava 11,9 FPS e mostrava 6. So compensa abrir mao da fila quando
     * o limite de FPS passa dos hertz da tela.
     */
    fun pcQueuedPresent(displayHz: Float): Boolean {
        val cap = if (pcUnlockFps) pcFpsCap else 30
        return pcVsync || (cap in 1..Math.round(displayHz))
    }

    fun toToml(game: SoulsGame): Map<String, Any> {
        val res = resolution.forGame(game)
        val opt = !safeGpu
        val adreno = DriverRepository.isAdreno()
        val isMali = DriverRepository.isMali(probe = true)
        val gpu = TurnipSupport.detect()
        val adrenoNum = if (gpu.adreno > 0) gpu.adreno else 0
        val lowAdreno = adreno && adrenoNum in 1..639
        val mobileLowOrMali = lowAdreno || isMali
        // O que o modo seguro mantem nas Adreno fracas. No Mi A3 (Adreno 610, Turnip) desligar as faixas unificadas, os
        // shaders especializados ou o alvo direto derruba a GPU no mundo do DS1; com os tres ela aguenta (DS1 12, DS2 14 FPS).
        val safeKeeps = opt || lowAdreno
        return linkedMapOf(
            "gpu_plugin" to "xenos",
            "game_data_root" to AppPaths.gameDir(game).absolutePath,
            "user_data_root" to AppPaths.userDataDir(game).absolutePath,
            "gpu_allow_invalid_fetch_constants" to true,
            "log_file" to AppPaths.lastRunLog(game).absolutePath,
            "draw_resolution_scale_x" to res.scale.coerceIn(1, 3),
            "draw_resolution_scale_y" to res.scale.coerceIn(1, 3),
            "draw_resolution_percent" to res.percent,
            "souls_drs_min_percent" to (if (dynamicResolution && res.scale == 1 && res.percent > 50) 50 else 0),
            "present_effect" to presentEffect,
            "present_fsr_quality_mode" to fsrQuality,
            "present_fsr_sharpness_reduction" to fsrSharpness.coerceIn(0.0, 2.0),
            "present_cas_additional_sharpness" to casSharpness.coerceIn(0.0, 1.0),
            "swap_post_effect" to fxaa,
            "anisotropic_override" to anisotropic.coerceIn(-1, 5),
            "souls_fps_limit" to if (game == SoulsGame.DS1) 30 else frameRate.coerceIn(0, 60),
            *(when (game) {
                SoulsGame.DS2 -> arrayOf("ds2_render_height" to res.guestHeight)
                SoulsGame.DS1 -> arrayOf("ds1_render_height" to res.guestHeight)
                else -> emptyArray()
            }),
            "souls_zerofg_mode" to frameGen.value,
            "souls_zerofg_max_height" to frameGen.maxHeight,
            "souls_zerofg_multiplier" to (if (frameGenMultiplier >= 3) 4 else 2),
            "dbz3_frame_interpolation" to (frameGen != FrameGenMode.OFF),
            "dbz3_frame_interpolation_quality" to frameGen.fallbackQuality,
            "dbz3_frameskip" to 0,
            "debug_overlay" to showFps,
            "debug_overlay_detail" to fpsDetail,
            "debug_overlay_language" to overlayLanguage(),
            "user_language" to resolvedXboxLanguageId(game),
            "souls_game_language" to gameLanguage.xboxId,
            "souls_ptbr_pack" to ptbrPackEnabled,
            "present_letterbox" to (aspect != "stretch"),
            "souls_aspect" to aspect,
            "souls_volume" to volume.coerceIn(0, 100),
            "vibration" to vibration,
            "left_stick_deadzone_percentage" to deadzone.coerceIn(0.0, 0.5),
            "right_stick_deadzone_percentage" to deadzone.coerceIn(0.0, 0.5),
            "log_level" to if (verboseLog) "debug" else "info",
            "dbz3_perf_logging" to perfLogging,
            "souls_safe_gpu" to safeGpu,
            // As chaves dbz3_* abaixo levam o valor efetivo (o modo seguro desliga, o Mali e o Adreno fraco ligam). A
            // escolha do usuario fica nestas, que sao as unicas que load() le (X2).
            KEY_USER_PREFS to 1,
            "souls_user_direct_resolve" to directResolve.coerceIn(0, 1),
            "souls_user_direct_resolve_fast" to directResolveFast,
            "souls_user_rt_direct" to rtDirect,
            "souls_user_spec_shaders" to specShaders,
            "souls_user_clear_to_1x" to clearTo1x,
            "souls_user_into_texture" to intoTexture,
            "souls_user_post_lite" to postLite,
            "souls_tight_render_area" to opt,
            "souls_unify_predicated_tiles" to safeKeeps,
            // R5: o ganho vem da unificacao dos tiles, nao do host_2x. Sem ela o DS1 desenha o quadro 3 vezes fora das
            // Adreno abaixo da 640 (RG Cube 16,6 -> 27,5 FPS com o MSAA 2x mantido; imagem igual).
            "souls_unify_without_host_2x" to (safeKeeps && game == SoulsGame.DS1),
            // O vkQueuePresentKHR destas GPUs prende a thread ate o quadro acabar: mandar a cena antes do fim do quadro deixa a
            // GPU comecar mais cedo (DS1, 20 min: Mi A3 19,7 -> 22,4 passos/s, RG Cube 27,5 -> 30,0). No DS2 e no RP5 nada muda.
            "souls_submit_after_resolve_draws" to (if (mobileLowOrMali && game == SoulsGame.DS1) 400 else 0),
            // A troca de imagem espera a GPU em outra thread, e o quadro seguinte ja vai sendo gravado. So no DS1 das Adreno
            // fracas (Mi A3 25 -> 30 passos/s); no DS2 e no RG Cube deu empate, e ali fica como estava.
            "souls_async_present" to (opt && lowAdreno && game == SoulsGame.DS1 && frameGen == FrameGenMode.OFF),
            // X3: o jogo entrega a imagem ja na rotacao da tela e o SurfaceFlinger deixa de compor pela GPU. Medido no Mi A3.
            "present_pre_rotation" to (opt && lowAdreno),
            "souls_fast_memexport_copy" to opt,
            "souls_direct_resolve_8888_only" to false,
            "swordman_skip_movies" to "",
            "readback_memexport" to false,
            "adrenotools_turbo" to adreno,
            "adrenotools_turbo_reassert_seconds" to 5,
            "dbz3_direct_resolve_texture" to if (opt) directResolve.coerceIn(0, 1) else 0,
            "dbz3_direct_resolve_skip_memory" to (opt && directResolveFast),
            // Resolve sem escrever a memoria do guest no Turnip: desligado na 0.4.5 por DEVICE_LOST no Turnip de
            // Adreno 7xx/8xx; no a6xx (Mi A3, Adreno 610) tira 6-7 ms de resolve por quadro (DS2 20,2 -> 24,4 FPS; DS1 24 -> 28,6 FPS).
            "swordman_skip_memory_turnip" to (opt && directResolveFast && gpu.gen == "a6xx"),
            "dbz3_rt_direct" to (safeKeeps && rtDirect),
            "dbz3_rt_direct_drop_transfers" to (opt && rtDirect),
            "dbz3_rt_keep_dc" to true,
            "dbz3_rt_dc_base0_to_pitch13" to false,
            "dbz3_rt_dc_base0_to_pitch16" to (game == SoulsGame.DS2),
            "dbz3_rt_dc_other" to true,
            "dbz3_rt_keep_cc" to false,
            "dbz3_rt_keep_cd" to false,
            "dbz3_rt_keep_dd" to false,
            "dbz3_rt_elide_restores" to false,
            "dbz3_skip_depth_restore" to false,
            "skip_overwritten_transfers" to opt,
            "skip_overwritten_transfers_cutout" to opt,
            "dbz3_hoist_uploads" to opt,
            "dbz3_resolve_early_transition" to opt,
            "dbz3_direct_resolve_draw" to opt,
            "swordman_rtt_storage" to true,
            "dbz3_ignore_fetch_lod_bias" to false,
            "dbz3_spec_texture_signs" to (safeKeeps && specShaders),
            "dbz3_tex_implicit_lod" to (safeKeeps && specShaders),
            // Mali (issues #5/#11, A/B no Poco X6 Pro em 2026-12-10): fp16, 7e3 -> R11G11B10 e host 2x -> 1x
            // nao mudaram o tempo de GPU do DS2 (32,4 contra 32,6 ms por quadro) e sao a fonte provavel da
            // perda de alpha e do banding relatados. O ds2-sotfs-recomp desenha certo no Mali sem eles.
            "swordman_ps_fp16" to false,
            // 1 (sem "0 * qualquer coisa = 0") + 8 (soma e multiplicacao fundidas) + 4, que limita rcp/rsq/exp/log ao
            // maior numero finito: sem o 4, um 0 * infinito deixava o personagem do DS2 todo preto em algumas cenas. O
            // DS1 da a mesma imagem sem ele, e no Mi A3 o 4 custa 1,3 FPS (25,1 contra 23,8).
            "spirv_ps_relaxed_math" to if (!safeKeeps || !specShaders) 0 else if (game == SoulsGame.DS2) 13 else 9,
            // X7: 32 fixa a ordem de bytes da leitura de vertices e gpu_native_vertex_fetch usa a leitura de vertices da
            // propria GPU; no replay de quadro os dois dao a mesma imagem, pixel a pixel. 16 funde multiplicacao e soma, que
            // o Turnip nao faz sozinho: muda o arredondamento de pontos isolados, entao so vale no Adreno fraco.
            "spirv_vs_relaxed_math" to (if (safeKeeps && specShaders) 9 else 0) + (if (opt) 32 else 0) +
                (if (opt && lowAdreno) 16 else 0),
            "gpu_native_vertex_fetch" to opt,
            "render_target_7e3_as_r11g11b10" to (opt && lowAdreno),
            "vulkan_texture_load_to_image" to false,
            "vulkan_bounded_fence_collection" to true,
            "vulkan_submit_on_primary_buffer_end" to false,
            "vulkan_async_skip_incomplete_frames" to false,
            "souls_async_no_placeholder" to true,
            "wait_reg_mem_backoff" to true,
            "vsync" to (!mobileLowOrMali || frameGen != FrameGenMode.OFF),
            "vulkan_allow_present_mode_mailbox" to (mobileLowOrMali && frameGen == FrameGenMode.OFF),
            "vulkan_allow_present_mode_immediate" to false,
            "vulkan_depth_4x_as_1x" to opt,
            "vulkan_samples_as_pixels_simple_ps" to opt,
            "msaa_4x_as_2x" to opt,
            "native_2x_msaa" to true,
            "souls_host_2x_as_1x" to (opt && lowAdreno),
            "dbz3_clear_to_1x" to (opt && clearTo1x),
            "dbz3_render_into_texture" to (opt && (intoTexture || mobileLowOrMali)),
            "dbz3_resolve_dedupe" to (opt && (postLite || mobileLowOrMali)),
            "dbz3_skip_null_draws" to opt,
            "dbz3_discard_full_overwrite" to opt,
            "dbz3_bl_native_present" to false,
            "dbz3_bl_native_linear_depth" to false,
            "dbz3_bl_native_post_lite" to false,
            "dbz3_bl_native_contour" to false,
            "dbz3_bl_native_downsample" to false,
            "dbz3_bl_native_blur" to false,
            "dbz3_bl_native_glow_composite" to false,
            "occlusion_query_enable" to false,
            "pc_width" to pcWidth.coerceIn(320, 3840),
            "pc_height" to pcHeight.coerceIn(240, 2160),
            "pc_unlock_fps" to pcUnlockFps,
            "pc_fps_cap" to pcFpsCap.coerceIn(30, 120),
            "pc_antialiasing" to pcAntialiasing,
            "pc_motion_blur" to pcMotionBlur,
            "pc_vsync" to pcVsync,
            "pc_dxvk_frame_gen" to pcDxvkFrameGen,
            "pc_dxvk_fp16" to pcDxvkFp16,
            "pc_debug_log" to pcDebugLog,
        )
    }

    /** As otimizacoes de GPU que o usuario liga e desliga, separadas do que vale no aparelho e no modo seguro. */
    internal data class GpuChoices(
        val directResolve: Int = 1,
        val directResolveFast: Boolean = true,
        val rtDirect: Boolean = true,
        val specShaders: Boolean = true,
        val clearTo1x: Boolean = true,
        val intoTexture: Boolean = false,
        val postLite: Boolean = false,
    ) {
        companion object {
            fun from(m: Map<String, String>): GpuChoices {
                fun b(k: String, d: Boolean) = m[k]?.toBooleanStrictOrNull() ?: d
                val def = GpuChoices()
                if (m.containsKey(KEY_USER_PREFS)) {
                    return GpuChoices(
                        directResolve = m["souls_user_direct_resolve"]?.toIntOrNull() ?: def.directResolve,
                        directResolveFast = b("souls_user_direct_resolve_fast", def.directResolveFast),
                        rtDirect = b("souls_user_rt_direct", def.rtDirect),
                        specShaders = b("souls_user_spec_shaders", def.specShaders),
                        clearTo1x = b("souls_user_clear_to_1x", def.clearTo1x),
                        intoTexture = b("souls_user_into_texture", def.intoTexture),
                        postLite = b("souls_user_post_lite", def.postLite),
                    )
                }
                // Arquivo da 0.6.2 ou anterior: so tem os valores efetivos. intoTexture e postLite vinham ligados pelo
                // aparelho, sem como saber quem ligou: voltam ao padrao (e o aparelho continua ligando onde precisa).
                val old = GpuChoices(
                    directResolve = m["dbz3_direct_resolve_texture"]?.toIntOrNull() ?: def.directResolve,
                    directResolveFast = b("dbz3_direct_resolve_skip_memory", def.directResolveFast),
                    rtDirect = b("dbz3_rt_direct", def.rtDirect),
                    specShaders = b("dbz3_spec_texture_signs", def.specShaders),
                    clearTo1x = b("dbz3_clear_to_1x", def.clearTo1x),
                )
                val allOff = old.directResolve == 0 && !old.directResolveFast && !old.rtDirect &&
                    !old.specShaders && !old.clearTo1x
                // As cinco desligadas juntas sao a marca do modo seguro, ligado agora ou em algum momento.
                return if (allOff || b("souls_safe_gpu", false)) def else old
            }
        }
    }

    companion object {
        /** Presente quando o arquivo separa a escolha do usuario do valor efetivo (0.6.3 em diante). */
        internal const val KEY_USER_PREFS = "souls_user_prefs"

        fun recommendedPreset(): GraphicsPreset {
            val gpu = TurnipSupport.detect()
            val adreno = if (gpu.adreno > 0) gpu.adreno else {
                Regex("Adreno.*?(\\d{3})", RegexOption.IGNORE_CASE)
                    .find(DriverRepository.gpuName(probe = false))
                    ?.groupValues?.get(1)?.toIntOrNull() ?: 0
            }
            val maliName = if (!DriverRepository.isAdreno()) DriverRepository.gpuName(probe = true) else ""
            val maliNum = Regex("Mali-G(\\d+)", RegexOption.IGNORE_CASE)
                .find(maliName)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val maliHighEnd = maliName.contains("Immortalis", true) || maliNum >= 610
            return when {
                adreno >= 800 || adreno >= 750 -> GraphicsPreset.ULTRA
                adreno >= 730 -> GraphicsPreset.HIGH
                adreno >= 640 -> GraphicsPreset.BALANCED
                adreno >= 619 -> GraphicsPreset.LIGHT
                DriverRepository.isXclipse(probe = true) -> GraphicsPreset.BALANCED
                maliHighEnd -> GraphicsPreset.LIGHT
                else -> GraphicsPreset.MINIMUM
            }
        }

        fun defaultPtbrPack(game: SoulsGame): Boolean {
            if (game != SoulsGame.DS1 && game != SoulsGame.DS1_PC) return false
            val lang = AppCompatDelegate.getApplicationLocales()[0]?.language ?: Locale.getDefault().language
            return lang == "pt"
        }

        fun load(game: SoulsGame): GameConfig {
            val file: File = AppPaths.userToml(game)
            if (!file.isFile) {
                return GameConfig(ptbrPackEnabled = defaultPtbrPack(game)).withPreset(recommendedPreset())
            }
            val m = TomlLite.read(file)
            fun b(k: String, d: Boolean) = m[k]?.toBooleanStrictOrNull() ?: d
            fun i(k: String, d: Int) = m[k]?.toIntOrNull() ?: d
            fun d(k: String, def: Double) = m[k]?.toDoubleOrNull() ?: def
            fun s(k: String, def: String) = m[k]?.ifBlank { def } ?: def

            val scale = i("draw_resolution_scale_x", 1)
            val pct = i("draw_resolution_percent", 100)
            val loadedFps = m["souls_fps_limit"]?.toIntOrNull()
                ?: m["frame_rate"]?.toIntOrNull()
                ?: 30
            val loadedFg = m["souls_zerofg_mode"]?.let { FrameGenMode.from(it, i("souls_zerofg_max_height", 1080)) }
                ?: if (b("dbz3_frame_interpolation", false)) FrameGenMode.BALANCED else FrameGenMode.OFF
            val gpu = GpuChoices.from(m)
            var cfg = GameConfig(
                resolution = InternalResolution.from(
                    scale, pct, i(if (game == SoulsGame.DS1) "ds1_render_height" else "ds2_render_height", 0),
                ),
                dynamicResolution = i("souls_drs_min_percent", 0) > 0,
                presentEffect = s("present_effect", "cas"),
                fsrQuality = s("present_fsr_quality_mode", "auto"),
                fsrSharpness = d("present_fsr_sharpness_reduction", 0.2),
                casSharpness = d("present_cas_additional_sharpness", 0.2),
                fxaa = s("swap_post_effect", "none"),
                anisotropic = i("anisotropic_override", -1),
                frameRate = if (game == SoulsGame.DS1) 30 else loadedFps,
                frameGen = loadedFg,
                frameGenMultiplier = if (i("souls_zerofg_multiplier", 2) >= 3) 4 else 2,
                showFps = b("debug_overlay", false),
                fpsDetail = s("debug_overlay_detail", "full"),
                aspect = if (s("souls_aspect", "original") == "stretch") "stretch" else "original",
                volume = i("souls_volume", 100).coerceIn(0, 100),
                vibration = b("vibration", true),
                deadzone = d("left_stick_deadzone_percentage", 0.05).coerceIn(0.0, 0.5),
                gameLanguage = GameLanguage.fromXboxId(m["souls_game_language"]?.toIntOrNull()),
                ptbrPackEnabled = b("souls_ptbr_pack", defaultPtbrPack(game)),
                verboseLog = s("log_level", "info") == "debug",
                perfLogging = b("dbz3_perf_logging", false),
                safeGpu = b("souls_safe_gpu", false),
                directResolve = gpu.directResolve,
                directResolveFast = gpu.directResolveFast,
                rtDirect = gpu.rtDirect,
                specShaders = gpu.specShaders,
                clearTo1x = gpu.clearTo1x,
                intoTexture = gpu.intoTexture,
                postLite = gpu.postLite,
                pcWidth = i("pc_width", 1280).coerceIn(320, 3840),
                pcHeight = i("pc_height", 720).coerceIn(240, 2160),
                pcUnlockFps = b("pc_unlock_fps", true),
                pcFpsCap = i("pc_fps_cap", 60).coerceIn(30, 120),
                pcAntialiasing = b("pc_antialiasing", false),
                pcMotionBlur = b("pc_motion_blur", false),
                pcVsync = b("pc_vsync", false),
                pcDxvkFrameGen = b("pc_dxvk_frame_gen", false),
                pcDxvkFp16 = b("pc_dxvk_fp16", false),
                pcDebugLog = b("pc_debug_log", false),
            )
            // Sincronia bidirecional: se o jogo PC modificou DarkSouls.ini mais recentemente, reflete na launcher
            if (game.isPc) {
                val ini = AppPaths.pcIniFile(game)
                if (ini.isFile && ini.lastModified() >= file.lastModified()) {
                    cfg = mergeFromPcIni(cfg, ini)
                }
            }
            return cfg
        }

        // Secao/chaves do DarkSouls.ini que o launcher controla. O resto do arquivo (escrito pelo jogo) fica intacto.
        private const val INI_WINDOW = "DisplaySettingWindow"
        private const val INI_FULL = "DisplaySettingFullScreen"
        private const val INI_FILTER = "DisplaySettingFilter"

        private fun mergeFromPcIni(base: GameConfig, ini: File): GameConfig {
            var w = base.pcWidth
            var h = base.pcHeight
            var aa = base.pcAntialiasing
            var blur = base.pcMotionBlur
            var sec = ""
            var hasWinSize = false
            runCatching {
                ini.forEachLine { raw ->
                    val line = raw.trim()
                    if (line.startsWith("[") && line.endsWith("]") && line.length >= 2) {
                        sec = line.substring(1, line.length - 1)
                        return@forEachLine
                    }
                    val eq = line.indexOf('=')
                    if (eq > 0) {
                        val k = line.substring(0, eq).trim()
                        val v = line.substring(eq + 1).trim().toIntOrNull() ?: return@forEachLine
                        when (k) {
                            "Width" -> if (v >= 320 && (sec == INI_WINDOW || (!hasWinSize && sec != INI_FULL))) {
                                w = v
                                if (sec == INI_WINDOW) hasWinSize = true
                            }
                            "Height" -> if (v >= 240 && (sec == INI_WINDOW || (!hasWinSize && sec != INI_FULL))) {
                                h = v
                                if (sec == INI_WINDOW) hasWinSize = true
                            }
                            "Antialiasing" -> aa = (v != 0)
                            "Blur" -> blur = (v != 0)
                            // RefreshRate e a taxa do modo de tela cheia do jogo, nao o limite de FPS do launcher.
                        }
                    }
                }
            }
            return base.copy(pcWidth = w, pcHeight = h, pcAntialiasing = aa, pcMotionBlur = blur)
        }

        /**
         * Mescla no DarkSouls.ini so as chaves gerenciadas (resolucao, AA, blur), mantendo todas as outras
         * secoes/chaves e a ordem do arquivo. Secoes ou chaves ausentes sao acrescentadas.
         */
        internal fun mergePcIniText(original: String, config: GameConfig): String {
            val managed = linkedMapOf(
                "DisplaySetting" to linkedMapOf("WindowMode" to "1"),
                INI_WINDOW to linkedMapOf("Width" to "${config.pcWidth}", "Height" to "${config.pcHeight}"),
                INI_FULL to linkedMapOf("Width" to "${maxOf(800, config.pcWidth)}", "Height" to "${maxOf(450, config.pcHeight)}"),
                INI_FILTER to linkedMapOf(
                    "Antialiasing" to if (config.pcAntialiasing) "1" else "0",
                    "Blur" to if (config.pcMotionBlur) "1" else "0",
                ),
            )
            val pending = managed.mapValues { (_, v) -> LinkedHashMap(v) }.toMutableMap()
            val out = ArrayList<String>()
            var sec: String? = null
            fun flush(s: String?) {
                val rest = s?.let { pending[it] } ?: return
                rest.forEach { (k, v) -> out += "$k=$v" }
                rest.clear()
            }
            val lines = if (original.isEmpty()) emptyList() else original.replace("\r\n", "\n").split('\n')
            for (raw in lines) {
                val line = raw.trim()
                if (line.startsWith("[") && line.endsWith("]") && line.length >= 2) {
                    flush(sec)
                    sec = line.substring(1, line.length - 1)
                    out += raw
                    continue
                }
                val eq = line.indexOf('=')
                val want = sec?.let { pending[it] }
                if (eq > 0 && want != null) {
                    val k = line.substring(0, eq).trim()
                    val v = want.remove(k)
                    if (v != null) {
                        out += "$k=$v"
                        continue
                    }
                }
                out += raw
            }
            flush(sec)
            while (out.isNotEmpty() && out.last().isBlank()) out.removeAt(out.size - 1)
            for ((s, rest) in pending) {
                if (rest.isEmpty()) continue
                out += "[$s]"
                rest.forEach { (k, v) -> out += "$k=$v" }
            }
            return out.joinToString("\r\n", postfix = "\r\n")
        }

        private fun writePcIni(game: SoulsGame, config: GameConfig) {
            val ini = AppPaths.pcIniFile(game)
            ini.parentFile?.mkdirs()
            runCatching {
                val original = if (ini.isFile) ini.readText() else ""
                TomlLite.writeAtomically(ini, mergePcIniText(original, config))
            }
        }

        /** O que o modo seguro muda em relacao a configuracao atual, para valer numa sessao so. */
        fun safeModeOverrides(game: SoulsGame): Map<String, String> {
            val config = load(game)
            return safeModeDiff(config.toToml(game), config.copy(safeGpu = true).toToml(game))
        }

        internal fun safeModeDiff(now: Map<String, Any>, safe: Map<String, Any>): Map<String, String> =
            safe.filter { (k, v) -> k != "souls_safe_gpu" && now[k] != v }.mapValues { it.value.toString() }

        fun save(game: SoulsGame, config: GameConfig) {
            runCatching {
                TomlLite.mergeWrite(AppPaths.userToml(game), config.toToml(game))
            }.onFailure { e ->
                AppLog.w("config", "Nao foi possivel gravar ${AppPaths.userToml(game).name} (somente leitura?): ${e.message}")
            }
            if (game.isPc) {
                writePcIni(game, config)
            }
        }
    }
}
