// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.data

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import com.dfdx047.bonfire.R
import java.io.File
import java.io.FileOutputStream

enum class LauncherSoundSlot(val key: String, val rawRes: Int) {
    THEME("theme", R.raw.theme_launcher),
    GAME_SWITCH("game_switch", R.raw.game_switch),
    ENTER_GAME("enter_game", R.raw.enter_game),
}

/**
 * Motor de audio da launcher (musica ambiente em loop perfeito + efeitos de troca de jogo e inicio).
 * - O tema padrao em OGG Vorbis (res/raw/theme_launcher.ogg) possui loop gapless nativo com
 *   crossfade harmonico de 4 s.
 * - Caso o usuario importe sua propria musica (ex.: MP3/WAV), o motor faz crossfade suave na
 *   transicao de loop para evitar corte seco.
 * - Suporta ligar/desligar, ajuste fino de volume ao vivo e importacao/restauracao de qualquer som.
 */
object LauncherAudio {
    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var prefs: LauncherPrefs? = null

    private var soundPool: SoundPool? = null
    private var switchSoundId: Int = 0
    private var switchLoaded: Boolean = false
    private var lastSwitchStreamId: Int = 0

    private var themePlayer: MediaPlayer? = null
    private var themeIsCustom: Boolean = false
    private var themeCurrentGain: Float = 0f
    private var themeTargetGain: Float = 0f
    private var foreground: Boolean = false
    private var fadeRunnable: Runnable? = null
    private var customLoopWatcher: Runnable? = null
    private var enterPlayer: MediaPlayer? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        if (appContext == null) {
            appContext = ctx
            AppPaths.init(ctx)
            prefs = LauncherPrefs(ctx)
            ensureSoundPool()
        }
    }

    fun customFile(slot: LauncherSoundSlot): File = File(AppPaths.audioDir, "custom_${slot.key}.aud")

    fun hasCustomSound(slot: LauncherSoundSlot): Boolean =
        customFile(slot).let { it.isFile && it.length() > 64L }

    fun customDisplayName(slot: LauncherSoundSlot): String? {
        if (!hasCustomSound(slot)) return null
        return prefs?.customSoundName(slot.key) ?: customFile(slot).name
    }

    /**
     * Importa qualquer arquivo de audio via SAF, valida com MediaPlayer e aplica imediatamente.
     * Deve ser chamado fora da UI thread (IO).
     */
    fun importCustomSound(context: Context, slot: LauncherSoundSlot, uri: Uri): String {
        init(context)
        val ctx = context.applicationContext
        AppPaths.audioDir.mkdirs()
        val tmp = File(AppPaths.audioDir, "tmp_${slot.key}.aud")
        val target = customFile(slot)

        val displayName = resolveDisplayName(ctx, uri) ?: "audio"
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tmp).use { output ->
                input.copyTo(output)
            }
        } ?: error("Nao foi possivel ler o arquivo de audio.")

        if (!tmp.isFile || tmp.length() < 64L) {
            tmp.delete()
            error("Arquivo de audio vazio ou invalido.")
        }

        // Valida que o Android consegue decodificar este arquivo antes de substituir o atual
        val probe = MediaPlayer()
        try {
            probe.setDataSource(tmp.absolutePath)
            probe.prepare()
        } catch (t: Throwable) {
            tmp.delete()
            throw IllegalArgumentException("Formato de audio nao suportado: ${t.message}", t)
        } finally {
            runCatching { probe.release() }
        }

        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }

        prefs?.setCustomSoundName(slot.key, displayName)
        main.post { onSlotReplaced(slot) }
        AppLog.i("audio", "Som customizado importado para ${slot.key}: $displayName (${target.length()} bytes)")
        return displayName
    }

    fun resetCustomSound(context: Context, slot: LauncherSoundSlot) {
        init(context)
        customFile(slot).delete()
        prefs?.setCustomSoundName(slot.key, null)
        main.post { onSlotReplaced(slot) }
        AppLog.i("audio", "Som ${slot.key} restaurado para o padrao")
    }

    private fun onSlotReplaced(slot: LauncherSoundSlot) {
        when (slot) {
            LauncherSoundSlot.THEME -> {
                releaseThemePlayer()
                if (foreground && (prefs?.launcherMusicEnabled == true)) {
                    startOrResumeTheme(fadeInMs = 500L)
                }
            }
            LauncherSoundSlot.GAME_SWITCH -> {
                reloadSwitchSound()
            }
            LauncherSoundSlot.ENTER_GAME -> {
                // Carregado sob demanda no playEnterGame()
            }
        }
    }

    fun onLauncherResume(context: Context) {
        init(context)
        foreground = true
        if (prefs?.launcherMusicEnabled == true) {
            startOrResumeTheme(fadeInMs = 700L)
        } else {
            pauseTheme(fadeOutMs = 200L)
        }
    }

    fun onLauncherPause() {
        foreground = false
        pauseTheme(fadeOutMs = 260L)
    }

    fun onSettingsChanged(context: Context) {
        init(context)
        val p = prefs ?: return
        if (!foreground) return
        if (p.launcherMusicEnabled && p.launcherMusicVolume > 0.005f) {
            val mp = themePlayer
            if (mp == null || !mp.isPlaying) {
                startOrResumeTheme(fadeInMs = 450L)
            } else {
                fadeThemeTo(effectiveMusicGain(), durationMs = 180L, pauseAtEnd = false)
            }
        } else {
            pauseTheme(fadeOutMs = 240L)
        }
    }

    fun playGameSwitch(context: Context, forcePreview: Boolean = false) {
        init(context)
        val p = prefs ?: return
        if (!forcePreview && !p.launcherSfxEnabled) return
        val vol = effectiveSfxGain(forcePreview)
        if (vol <= 0.005f) return

        ensureSoundPool()
        val sp = soundPool
        if (sp != null && switchLoaded && switchSoundId != 0) {
            if (lastSwitchStreamId != 0) {
                runCatching { sp.stop(lastSwitchStreamId) }
            }
            lastSwitchStreamId = sp.play(switchSoundId, vol, vol, 1, 0, 1.0f)
        } else {
            // Fallback imediato caso o SoundPool ainda esteja decodificando no primeiro frame
            playOneShot(LauncherSoundSlot.GAME_SWITCH, vol)
        }
    }

    fun playEnterGame(context: Context, fadeOutMusic: Boolean = true, forcePreview: Boolean = false) {
        init(context)
        val p = prefs ?: return
        if (fadeOutMusic) {
            pauseTheme(fadeOutMs = 280L)
        }
        if (!forcePreview && !p.launcherSfxEnabled) return
        val vol = effectiveSfxGain(forcePreview)
        if (vol <= 0.005f) return
        playOneShot(LauncherSoundSlot.ENTER_GAME, vol)
    }

    private fun playOneShot(slot: LauncherSoundSlot, vol: Float) {
        val ctx = appContext ?: return
        runCatching {
            enterPlayer?.let { prev ->
                runCatching { if (prev.isPlaying) prev.stop() }
                runCatching { prev.release() }
            }
            enterPlayer = null

            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            val custom = customFile(slot)
            if (custom.isFile && custom.length() > 64L) {
                mp.setDataSource(custom.absolutePath)
            } else {
                ctx.resources.openRawResourceFd(slot.rawRes).use { afd ->
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            }
            mp.setVolume(vol, vol)
            mp.setOnCompletionListener { player ->
                runCatching { player.release() }
                if (enterPlayer === player) enterPlayer = null
            }
            mp.setOnErrorListener { player, _, _ ->
                runCatching { player.release() }
                if (enterPlayer === player) enterPlayer = null
                true
            }
            mp.prepare()
            mp.start()
            enterPlayer = mp
        }
    }

    private fun ensureSoundPool() {
        if (soundPool != null) return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val sp = SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(attrs)
            .build()
        sp.setOnLoadCompleteListener { _, sampleId, status ->
            if (sampleId == switchSoundId && status == 0) {
                switchLoaded = true
            }
        }
        soundPool = sp
        reloadSwitchSound()
    }

    private fun reloadSwitchSound() {
        val sp = soundPool ?: return
        val ctx = appContext ?: return
        if (switchSoundId != 0) {
            runCatching { sp.unload(switchSoundId) }
            switchSoundId = 0
            switchLoaded = false
        }
        val custom = customFile(LauncherSoundSlot.GAME_SWITCH)
        switchSoundId = runCatching {
            if (custom.isFile && custom.length() > 64L) {
                sp.load(custom.absolutePath, 1)
            } else {
                sp.load(ctx, LauncherSoundSlot.GAME_SWITCH.rawRes, 1)
            }
        }.getOrDefault(0)
    }

    private fun startOrResumeTheme(fadeInMs: Long) {
        val ctx = appContext ?: return
        val target = effectiveMusicGain()
        if (target <= 0.005f) return

        var mp = themePlayer
        if (mp == null) {
            mp = createThemePlayer(ctx) ?: return
            themePlayer = mp
            themeCurrentGain = 0f
        }
        runCatching {
            mp.setVolume(themeCurrentGain, themeCurrentGain)
            if (!mp.isPlaying) {
                mp.start()
            }
            fadeThemeTo(target, durationMs = fadeInMs, pauseAtEnd = false)
            if (themeIsCustom) startCustomLoopWatcher()
        }.onFailure {
            releaseThemePlayer()
        }
    }

    private fun createThemePlayer(ctx: Context): MediaPlayer? = runCatching {
        val mp = MediaPlayer()
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        val custom = customFile(LauncherSoundSlot.THEME)
        if (custom.isFile && custom.length() > 64L) {
            mp.setDataSource(custom.absolutePath)
            themeIsCustom = true
        } else {
            ctx.resources.openRawResourceFd(LauncherSoundSlot.THEME.rawRes).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            themeIsCustom = false
        }
        mp.isLooping = true
        mp.setVolume(0f, 0f)
        mp.prepare()
        mp
    }.getOrNull()

    /**
     * Quando o usuario importa uma musica propria (que pode nao ter sido preparada para loop),
     * aplica um micro fade-out/fade-in suave perto do fim da faixa para disfarcar cortes secos.
     */
    private fun startCustomLoopWatcher() {
        stopCustomLoopWatcher()
        val r = object : Runnable {
            override fun run() {
                val mp = themePlayer ?: return
                if (!themeIsCustom || !foreground) return
                runCatching {
                    val dur = mp.duration
                    if (dur > 4000 && mp.isPlaying) {
                        val pos = mp.currentPosition
                        val remain = dur - pos
                        val base = effectiveMusicGain()
                        val factor = when {
                            remain < 900 -> (remain / 900f).coerceIn(0.05f, 1f)
                            pos < 650 -> (pos / 650f).coerceIn(0.05f, 1f)
                            else -> 1f
                        }
                        if (fadeRunnable == null) {
                            val g = base * factor
                            themeCurrentGain = g
                            mp.setVolume(g, g)
                        }
                    }
                }
                main.postDelayed(this, 60L)
            }
        }
        customLoopWatcher = r
        main.postDelayed(r, 120L)
    }

    private fun stopCustomLoopWatcher() {
        customLoopWatcher?.let { main.removeCallbacks(it) }
        customLoopWatcher = null
    }

    private fun pauseTheme(fadeOutMs: Long) {
        stopCustomLoopWatcher()
        val mp = themePlayer ?: return
        if (!runCatching { mp.isPlaying }.getOrDefault(false)) return
        fadeThemeTo(0f, durationMs = fadeOutMs, pauseAtEnd = true)
    }

    private fun fadeThemeTo(target: Float, durationMs: Long, pauseAtEnd: Boolean) {
        fadeRunnable?.let { main.removeCallbacks(it) }
        fadeRunnable = null
        val mp = themePlayer ?: return
        themeTargetGain = target
        val start = themeCurrentGain
        if (durationMs <= 16L) {
            themeCurrentGain = target
            runCatching {
                mp.setVolume(target, target)
                if (pauseAtEnd && mp.isPlaying) mp.pause()
            }
            return
        }
        val stepMs = 25L
        val steps = (durationMs / stepMs).toInt().coerceAtLeast(1)
        var step = 0
        val r = object : Runnable {
            override fun run() {
                val player = themePlayer ?: return
                step++
                val t = (step.toFloat() / steps.toFloat()).coerceIn(0f, 1f)
                // Curva suave cubic-ease
                val eased = t * t * (3f - 2f * t)
                val v = start + (target - start) * eased
                themeCurrentGain = v
                runCatching { player.setVolume(v, v) }
                if (step < steps) {
                    main.postDelayed(this, stepMs)
                } else {
                    fadeRunnable = null
                    if (pauseAtEnd) {
                        runCatching { if (player.isPlaying) player.pause() }
                    }
                }
            }
        }
        fadeRunnable = r
        main.post(r)
    }

    private fun releaseThemePlayer() {
        fadeRunnable?.let { main.removeCallbacks(it) }
        fadeRunnable = null
        stopCustomLoopWatcher()
        themePlayer?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        themePlayer = null
        themeCurrentGain = 0f
    }

    // Curva logaritmica/quadratica suave para que 25%-30% seja realmente sutil e agradavel
    private fun effectiveMusicGain(): Float {
        val raw = prefs?.launcherMusicVolume ?: 0.26f
        return (raw * raw * 0.72f + raw * 0.28f).coerceIn(0f, 0.85f)
    }

    private fun effectiveSfxGain(forcePreview: Boolean): Float {
        val raw = prefs?.launcherSfxVolume ?: 0.70f
        val base = if (forcePreview && raw < 0.2f) 0.55f else raw
        return (base * base * 0.6f + base * 0.4f).coerceIn(0f, 1.0f)
    }

    private fun resolveDisplayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')
    }.getOrNull()
}
