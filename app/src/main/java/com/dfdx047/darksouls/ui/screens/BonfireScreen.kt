package com.dfdx047.darksouls.ui.screens

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dfdx047.darksouls.R
import com.dfdx047.darksouls.data.GameInstallInfo
import com.dfdx047.darksouls.data.SoulsGame
import com.dfdx047.darksouls.ui.theme.BonfireColors
import com.dfdx047.darksouls.ui.theme.BonfireMenuStyle
import com.dfdx047.darksouls.ui.theme.BonfireSubtitleStyle
import com.dfdx047.darksouls.ui.theme.BonfireTitleStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private data class EmberSpec(
    val xFraction: Float,
    val phaseOffset: Float,
    val speed: Float,
    val driftPx: Float,
    val radiusDp: Float,
)

private val EMBERS = listOf(
    EmberSpec(0.490f, 0.15f, 1.00f, -26f, 2.0f),
    EmberSpec(0.500f, 0.55f, 0.80f, -32f, 2.2f),
    EmberSpec(0.510f, 0.35f, 1.15f, -22f, 1.8f),
    EmberSpec(0.484f, 0.72f, 0.68f, -38f, 2.4f),
    EmberSpec(0.506f, 0.08f, 0.90f, -28f, 1.9f),
    EmberSpec(0.516f, 0.86f, 0.75f, -34f, 2.1f),
    EmberSpec(0.495f, 0.44f, 1.05f, -20f, 1.6f),
    EmberSpec(0.503f, 0.64f, 0.85f, -30f, 2.0f),
)

/**
 * Leitura suavizada do sensor de inclinacao (gravidade/acelerometro) normalizada em [-1f, 1f]
 * nos eixos da tela atual (respeitando rotacao retrato/paisagem).
 */
@Composable
private fun rememberParallaxTilt(): State<Offset> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(Offset.Zero) }

    DisposableEffect(context) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sm == null || sensor == null) {
            return@DisposableEffect onDispose {}
        }

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        var baseX: Float? = null
        var baseY: Float? = null
        var curX = 0f
        var curY = 0f

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rawX = event.values[0]
                val rawY = event.values[1]
                @Suppress("DEPRECATION")
                val rot = wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
                // Mapeia os eixos do sensor para os eixos da tela (X = esquerda/direita, Y = cima/baixo)
                val (sx, sy) = when (rot) {
                    Surface.ROTATION_90 -> -rawY to rawX
                    Surface.ROTATION_180 -> -rawX to -rawY
                    Surface.ROTATION_270 -> rawY to -rawX
                    else -> rawX to rawY
                }
                if (baseX == null || baseY == null) {
                    baseX = sx
                    baseY = sy
                }
                // Recalibra o ponto neutro muito devagar para nao ficar "preso" se o usuario mudar de postura
                baseX = baseX!! + (sx - baseX!!) * 0.008f
                baseY = baseY!! + (sy - baseY!!) * 0.008f

                val targetX = ((sx - baseX!!) / 4.2f).coerceIn(-1f, 1f)
                val targetY = ((sy - baseY!!) / 4.2f).coerceIn(-1f, 1f)
                // Filtro passa-baixa responsivo e suave
                curX += (targetX - curX) * 0.16f
                curY += (targetY - curY) * 0.16f
                state.value = Offset(curX, curY)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(listener) }
    }
    return state
}

/**
 * Tela principal "Fogueira" — proposta Fogueira.dc.html com artes HD alinhadas, resposta instantanea
 * e efeito parallax em 3 camadas (cavaleiros ao fundo, fogueira/espada/brasas no plano medio, titulos a frente).
 */
@Composable
fun BonfireScreen(
    selected: SoulsGame,
    installs: Map<SoulsGame, GameInstallInfo>,
    onSelect: (SoulsGame) -> Unit,
    onStart: () -> Unit,
    onSettings: () -> Unit,
    onExit: () -> Unit,
) {
    val ds1Active = selected == SoulsGame.DS1
    val ds2Active = selected == SoulsGame.DS2

    // Resposta imediata na escolha do jogo (sem delay) + margem extra de escala para o parallax nunca revelar bordas
    val ds1Scale by animateFloatAsState(if (ds1Active) 1.10f else 1.07f, tween(70, easing = FastOutSlowInEasing), label = "s1")
    val ds2Scale by animateFloatAsState(if (ds2Active) 1.10f else 1.07f, tween(70, easing = FastOutSlowInEasing), label = "s2")
    val ds1Lit by animateFloatAsState(if (ds1Active) 1.0f else 0.0f, tween(60), label = "l1")
    val ds2Lit by animateFloatAsState(if (ds2Active) 1.0f else 0.0f, tween(60), label = "l2")
    val ds1TitleAlpha by animateFloatAsState(if (ds1Active) 1.0f else 0.35f, tween(60), label = "o1")
    val ds2TitleAlpha by animateFloatAsState(if (ds2Active) 1.0f else 0.35f, tween(60), label = "o2")

    val inf = rememberInfiniteTransition(label = "bonfire")
    val glowPulse by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glow",
    )
    val emberClock by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(5200, easing = LinearEasing), RepeatMode.Restart),
        label = "embers",
    )
    // Respiracao suave de parallax mesmo com o aparelho apoiado numa mesa
    val driftPhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "drift",
    )

    val tilt by rememberParallaxTilt()
    val density = LocalDensity.current

    // Vetor final combinado: sensor de inclinacao + micro-movimento atmosferico continuo
    val px = (tilt.x + sin(driftPhase) * 0.14f).coerceIn(-1.15f, 1.15f)
    val py = (tilt.y + cos(driftPhase * 0.85f) * 0.10f).coerceIn(-1.15f, 1.15f)

    val bgOffsetX = with(density) { (px * 22.dp.toPx()) }
    val bgOffsetY = with(density) { (py * 14.dp.toPx()) }
    val midOffsetX = with(density) { (px * 9.dp.toPx()) }
    val midOffsetY = with(density) { (py * 5.dp.toPx()) }
    val fgOffsetX = with(density) { (-px * 7.dp.toPx()) }
    val fgOffsetY = with(density) { (-py * 4.dp.toPx()) }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(BonfireColors.Abyss),
    ) {
        val landscape = maxWidth >= maxHeight
        val compact = minOf(maxWidth, maxHeight) < 420.dp

        // 1. Camada de fundo: duas metades clicaveis com parallax 3D suave
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                HalfArtPane(
                    drawableRes = R.drawable.art_ds1,
                    verticalBias = 0f,
                    scale = ds1Scale,
                    lit = ds1Lit,
                    parallaxX = bgOffsetX,
                    parallaxY = bgOffsetY,
                    onClick = { onSelect(SoulsGame.DS1) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                HalfArtPane(
                    drawableRes = R.drawable.art_ds2,
                    verticalBias = 0f,
                    scale = ds2Scale,
                    lit = ds2Lit,
                    parallaxX = bgOffsetX,
                    parallaxY = bgOffsetY,
                    onClick = { onSelect(SoulsGame.DS2) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                HalfArtPane(
                    drawableRes = R.drawable.art_ds1,
                    verticalBias = -0.06f,
                    scale = ds1Scale,
                    lit = ds1Lit,
                    parallaxX = bgOffsetX,
                    parallaxY = bgOffsetY,
                    onClick = { onSelect(SoulsGame.DS1) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                HalfArtPane(
                    drawableRes = R.drawable.art_ds2,
                    verticalBias = -0.06f,
                    scale = ds2Scale,
                    lit = ds2Lit,
                    parallaxX = bgOffsetX,
                    parallaxY = bgOffsetY,
                    onClick = { onSelect(SoulsGame.DS2) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }

        // 2. Camada media: vinheta + divisoria + halo da fogueira + espada espiral + brasas com parallax intermediario
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.42f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.85f),
                    ),
                    center = Offset(w * 0.5f, h * 0.45f),
                    radius = maxOf(w, h) * 0.65f,
                ),
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.50f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.92f),
                    ),
                ),
            )

            // Divisoria central fixa
            if (landscape) {
                val divW = 2.5.dp.toPx()
                drawRect(
                    color = Color.Black,
                    topLeft = Offset(w * 0.5f - divW * 0.85f, 0f),
                    size = Size(divW * 1.7f, h),
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Black,
                            0.55f to Color(0xFF1A120C),
                            1.0f to BonfireColors.Cinder,
                        ),
                    ),
                    topLeft = Offset(w * 0.5f - divW * 0.5f, 0f),
                    size = Size(divW, h),
                )
            } else {
                val divH = 2.5.dp.toPx()
                drawRect(
                    brush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Black,
                            0.35f to Color(0xFF1A120C),
                            0.50f to BonfireColors.Cinder,
                            0.65f to Color(0xFF1A120C),
                            1.0f to Color.Black,
                        ),
                    ),
                    topLeft = Offset(0f, h * 0.5f - divH * 0.5f),
                    size = Size(w, divH),
                )
            }

            // Halo da fogueira com parallax medio
            val pulseAlpha = 0.76f + 0.24f * glowPulse
            val pulseScale = 0.97f + 0.09f * glowPulse
            val fireRadius = (if (landscape) w * 0.24f else w * 0.55f) * pulseScale
            val fireCenter = Offset(w * 0.5f + midOffsetX * 0.5f, h + fireRadius * 0.12f + midOffsetY * 0.4f)
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFFFF963C).copy(alpha = 0.78f * pulseAlpha),
                        0.36f to Color(0xFFE65A14).copy(alpha = 0.36f * pulseAlpha),
                        0.72f to Color(0xFF781E00).copy(alpha = 0.0f),
                    ),
                    center = fireCenter,
                    radius = fireRadius,
                ),
                radius = fireRadius,
                center = fireCenter,
            )

            // Espada Espiral (Coiled Sword) com parallax medio
            val swordH = if (landscape) h * 0.21f else h * 0.14f
            val swordBaseY = h - (if (landscape) 54.dp.toPx() else 66.dp.toPx()) + midOffsetY * 0.5f
            val swordTopY = swordBaseY - swordH
            val cx = w * 0.5f + midOffsetX * 0.4f
            rotate(degrees = -6f, pivot = Offset(cx, swordBaseY)) {
                val thick = (swordH * 0.036f).coerceIn(3f, 8f)
                val highlight = (swordH * 0.01f).coerceIn(1f, 2.5f)
                drawLine(
                    color = Color(0xFF2B221B),
                    start = Offset(cx, swordTopY),
                    end = Offset(cx, swordBaseY),
                    strokeWidth = thick,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = Color(0xFFFFB066).copy(alpha = 0.55f * pulseAlpha),
                    start = Offset(cx, swordTopY),
                    end = Offset(cx, swordBaseY),
                    strokeWidth = highlight,
                    cap = StrokeCap.Round,
                )
                val guardY = swordTopY + swordH * 0.20f
                val guardHalf = swordH * 0.11f
                drawLine(
                    color = Color(0xFF2B221B),
                    start = Offset(cx - guardHalf, guardY),
                    end = Offset(cx + guardHalf, guardY),
                    strokeWidth = thick,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = Color(0xFF5A4636),
                    start = Offset(cx, swordTopY + swordH * 0.04f),
                    end = Offset(cx, swordTopY + swordH * 0.17f),
                    strokeWidth = thick * 0.65f,
                    cap = StrokeCap.Round,
                )
            }

            // Brasas (embers) com parallax mais proximo
            val riseDist = h * 0.72f
            for (e in EMBERS) {
                val t = (emberClock * e.speed + e.phaseOffset) % 1f
                val alpha = when {
                    t < 0.12f -> t / 0.12f
                    else -> (1f - t).coerceIn(0f, 1f)
                }
                val ex = w * e.xFraction + e.driftPx * t * (if (landscape) 1.2f else 0.8f) + midOffsetX * 1.1f
                val ey = (h - 32.dp.toPx()) - riseDist * t + midOffsetY * 0.9f
                val r = e.radiusDp.dp.toPx()
                drawCircle(
                    color = Color(0xFFFF7828).copy(alpha = 0.45f * alpha),
                    radius = r * 2.8f,
                    center = Offset(ex, ey),
                )
                drawCircle(
                    color = BonfireColors.Ember.copy(alpha = 0.95f * alpha),
                    radius = r,
                    center = Offset(ex, ey),
                )
            }
        }

        // 3. Camada frontal: Titulos + Subtitulos com contra-parallax sutil
        val titleSize = when {
            landscape && compact -> 26.sp
            landscape -> 38.sp
            else -> 32.sp
        }
        val subSize = if (compact) 15.sp else 19.sp
        val ds1Info = installs[SoulsGame.DS1]
        val ds2Info = installs[SoulsGame.DS2]

        val fgModifier = Modifier.graphicsLayer {
            translationX = fgOffsetX
            translationY = fgOffsetY
        }

        if (landscape) {
            Row(
                fgModifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = if (compact) 16.dp else 32.dp),
            ) {
                TitleBlock(
                    title = stringResource(R.string.bonfire_ds1_title),
                    subtitle = stringResource(R.string.port_subtitle),
                    statusText = if (ds1Info?.ready == true) stringResource(R.string.bonfire_status_ready) else null,
                    alpha = ds1TitleAlpha,
                    titleSize = titleSize,
                    subSize = subSize,
                    modifier = Modifier.weight(1f),
                )
                TitleBlock(
                    title = stringResource(R.string.bonfire_ds2_title),
                    subtitle = stringResource(R.string.port_subtitle),
                    statusText = if (ds2Info?.ready == true) stringResource(R.string.bonfire_status_ready) else null,
                    alpha = ds2TitleAlpha,
                    titleSize = titleSize,
                    subSize = subSize,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            Column(
                fgModifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    TitleBlock(
                        title = stringResource(R.string.bonfire_ds1_title),
                        subtitle = stringResource(R.string.port_subtitle),
                        statusText = if (ds1Info?.ready == true) stringResource(R.string.bonfire_status_ready) else null,
                        alpha = ds1TitleAlpha,
                        titleSize = titleSize,
                        subSize = subSize,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    TitleBlock(
                        title = stringResource(R.string.bonfire_ds2_title),
                        subtitle = stringResource(R.string.port_subtitle),
                        statusText = if (ds2Info?.ready == true) stringResource(R.string.bonfire_status_ready) else null,
                        alpha = ds2TitleAlpha,
                        titleSize = titleSize,
                        subSize = subSize,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        }

        // 4. Menu minimalista na base (INICIAR · CONFIGURACOES · SAIR)
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(bottom = if (compact) 10.dp else 18.dp, start = 16.dp, end = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 28.dp else 52.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BonfireMenuItem(stringResource(R.string.bonfire_start), emphasize = true, onClick = onStart)
            BonfireMenuItem(stringResource(R.string.bonfire_settings), emphasize = false, onClick = onSettings)
            BonfireMenuItem(stringResource(R.string.bonfire_exit), emphasize = false, onClick = onExit)
        }
    }
}

@Composable
private fun HalfArtPane(
    drawableRes: Int,
    verticalBias: Float,
    scale: Float,
    lit: Float,
    parallaxX: Float,
    parallaxY: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val filter = remember(lit) {
        val sat = 0.10f + 0.90f * lit
        val bri = 0.30f + 0.70f * lit
        val satMat = ColorMatrix().apply { setToSaturation(sat) }
        val briMat = ColorMatrix(
            floatArrayOf(
                bri, 0f, 0f, 0f, 0f,
                0f, bri, 0f, 0f, 0f,
                0f, 0f, bri, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        briMat.timesAssign(satMat)
        ColorFilter.colorMatrix(briMat)
    }

    Box(
        modifier
            .clipToBounds()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Image(
            painter = painterResource(drawableRes),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = BiasAlignment(0f, verticalBias),
            colorFilter = filter,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = parallaxX
                    translationY = parallaxY
                },
        )
    }
}

@Composable
private fun TitleBlock(
    title: String,
    subtitle: String,
    statusText: String?,
    alpha: Float,
    titleSize: androidx.compose.ui.unit.TextUnit,
    subSize: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .alpha(alpha)
            .padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = BonfireTitleStyle.copy(
                fontSize = titleSize,
                lineHeight = titleSize * 1.05f,
                shadow = Shadow(color = Color.Black, offset = Offset(0f, 4f), blurRadius = 22f),
            ),
            color = BonfireColors.Parchment,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = BonfireSubtitleStyle.copy(
                fontSize = subSize,
                shadow = Shadow(color = Color.Black, offset = Offset(0f, 2f), blurRadius = 10f),
            ),
            color = BonfireColors.Ash,
            textAlign = TextAlign.Center,
        )
        if (statusText != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "✦ $statusText",
                style = BonfireSubtitleStyle.copy(fontSize = 14.sp),
                color = BonfireColors.EmberHover.copy(alpha = 0.85f),
            )
        }
    }
}

@Composable
private fun BonfireMenuItem(
    text: String,
    emphasize: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val color = when {
        pressed -> BonfireColors.EmberHover
        emphasize -> BonfireColors.Parchment
        else -> BonfireColors.Ash
    }
    Box(
        Modifier
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = BonfireMenuStyle.copy(
                fontSize = 14.sp,
                shadow = Shadow(
                    color = if (pressed || emphasize) Color(0xAAFF7828) else Color.Black,
                    offset = Offset(0f, 2f),
                    blurRadius = if (pressed) 16f else 8f,
                ),
            ),
            color = color,
            maxLines = 1,
        )
    }
}
