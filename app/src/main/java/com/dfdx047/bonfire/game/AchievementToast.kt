// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.game

import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Smartphone
import br.com.stationz.cloud.StationCloud
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.Achievements
import com.dfdx047.bonfire.data.SoulsGame
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Sintetizador leve de sino/harpa (duas notas harmonicas quentes em E5 -> B5) tocado ao desbloquear
 * uma conquista in-game. Nao depende de assets externos nem interfere no stream de audio do SDL.
 */
object AchievementChime {
    private const val SAMPLE_RATE = 44_100
    private const val DURATION_SEC = 0.85

    fun play(volumePercent: Int = 100) {
        val gain = (volumePercent.coerceIn(0, 100) / 100.0) * 0.42
        if (gain <= 0.005) return
        Thread(
            {
                runCatching {
                    val count = (SAMPLE_RATE * DURATION_SEC).toInt()
                    val pcm = ShortArray(count)
                    val note2Start = (SAMPLE_RATE * 0.14).toInt()
                    for (i in 0 until count) {
                        val t1 = i.toDouble() / SAMPLE_RATE
                        val env1 = (1.0 - exp(-t1 * 65.0)) * exp(-t1 * 4.8)
                        var s = env1 * (
                            0.66 * sin(2.0 * PI * 659.25 * t1) +
                                0.24 * sin(2.0 * PI * 1318.50 * t1) +
                                0.10 * sin(2.0 * PI * 1977.75 * t1)
                            )
                        if (i >= note2Start) {
                            val t2 = (i - note2Start).toDouble() / SAMPLE_RATE
                            val env2 = (1.0 - exp(-t2 * 70.0)) * exp(-t2 * 3.8)
                            s += env2 * (
                                0.72 * sin(2.0 * PI * 987.77 * t2) +
                                    0.22 * sin(2.0 * PI * 1975.53 * t2) +
                                    0.08 * sin(2.0 * PI * 1480.0 * t2)
                                )
                        }
                        val sample = (s * gain * Short.MAX_VALUE).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        pcm[i] = sample.toShort()
                    }

                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    val format = AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                    val track = AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(pcm.size * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    Thread.sleep(950L)
                    runCatching { track.stop() }
                    track.release()
                }
            },
            "AchievementChime",
        ).apply {
            isDaemon = true
            start()
        }
    }
}

/**
 * Notificacao flutuante minimalista exibida no topo central da tela quando o jogador desbloqueia
 * uma conquista in-game. Segue automaticamente o tema ativo (Fogueira ou Material You).
 */
@Composable
fun AchievementToastBanner(
    event: NativeGameState.UnlockedAchievement?,
    game: SoulsGame,
    stationZFooterMode: Int = StationCloud.FOOTER_NONE,
    modifier: Modifier = Modifier,
) {
    val visible = event != null
    val shown = remember(event) { event }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(
            animationSpec = tween(320, easing = FastOutSlowInEasing),
            initialOffsetY = { -it - 36 },
        ) + fadeIn(tween(260)),
        exit = slideOutVertically(
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            targetOffsetY = { -it - 28 },
        ) + fadeOut(tween(220)),
    ) {
        if (shown != null) {
            val cs = MaterialTheme.colorScheme
            val iconFile: File? = remember(game, shown.imageId) {
                Achievements.iconFileFor(game, shown.imageId)
            }
            val bitmap = remember(iconFile?.absolutePath) {
                iconFile?.let { runCatching { BitmapFactory.decodeFile(it.absolutePath)?.asImageBitmap() }.getOrNull() }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = cs.surfaceContainerHigh.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.65f)),
                shadowElevation = 10.dp,
                modifier = Modifier.widthIn(min = 250.dp, max = 370.dp),
            ) {
                Row(
                    modifier = Modifier
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    cs.primary.copy(alpha = 0.16f),
                                    Color.Transparent,
                                ),
                            ),
                        )
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(cs.primaryContainer.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = shown.label,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.EmojiEvents,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ach_toast_header).uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.5.sp,
                                letterSpacing = 1.1.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = shown.label.ifBlank { "#${shown.id}" },
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.5.sp),
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (shown.description.isNotBlank()) {
                            Text(
                                text = shown.description,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (stationZFooterMode == StationCloud.FOOTER_CLOUD ||
                            stationZFooterMode == StationCloud.FOOTER_PHONE
                        ) {
                            val isCloud = stationZFooterMode == StationCloud.FOOTER_CLOUD
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(top = 2.dp),
                            ) {
                                Icon(
                                    imageVector = if (isCloud) Icons.Rounded.CloudDone else Icons.Rounded.Smartphone,
                                    contentDescription = null,
                                    tint = cs.onSurfaceVariant.copy(alpha = 0.85f),
                                    modifier = Modifier.size(11.dp),
                                )
                                Text(
                                    text = stringResource(
                                        if (isCloud) R.string.ach_toast_footer_cloud else R.string.ach_toast_footer_phone,
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                    color = cs.onSurfaceVariant.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (shown.gamerscore > 0) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = cs.primary.copy(alpha = 0.18f),
                            border = BorderStroke(0.75.dp, cs.primary.copy(alpha = 0.45f)),
                        ) {
                            Text(
                                text = if (game.isPs4) "+${shown.gamerscore} pts" else "+${shown.gamerscore}G",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = cs.primary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
