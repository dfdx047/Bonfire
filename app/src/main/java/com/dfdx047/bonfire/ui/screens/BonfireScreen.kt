package com.dfdx047.bonfire.ui.screens

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.RectangleShape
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.AchievementsCatalog
import com.dfdx047.bonfire.data.GameInstallInfo
import com.dfdx047.bonfire.data.InstallStatus
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.ui.CompactNavLegend
import com.dfdx047.bonfire.ui.GamepadAction
import com.dfdx047.bonfire.ui.NavHint
import com.dfdx047.bonfire.ui.theme.BonfireColors
import com.dfdx047.bonfire.ui.theme.BonfireMenuStyle
import com.dfdx047.bonfire.ui.theme.BonfireSubtitleStyle
import com.dfdx047.bonfire.ui.theme.BonfireTitleStyle
import kotlinx.coroutines.flow.SharedFlow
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

enum class BonfireFocus { COVERS, PROFILE, START, SETTINGS, EXIT }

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
                baseX = baseX!! + (sx - baseX!!) * 0.008f
                baseY = baseY!! + (sy - baseY!!) * 0.008f

                val targetX = ((sx - baseX!!) / 4.2f).coerceIn(-1f, 1f)
                val targetY = ((sy - baseY!!) / 4.2f).coerceIn(-1f, 1f)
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

/** Um painel de capa da Fogueira: os tres jogos usam o mesmo componente e os mesmos efeitos. */
private data class CoverSpec(
    val game: SoulsGame,
    val art: Int,
    val title: Int,
    val subtitle: Int,
)

private val COVERS = listOf(
    CoverSpec(SoulsGame.DS1, R.drawable.art_ds1, R.string.bonfire_ds1_title, R.string.port_subtitle),
    CoverSpec(SoulsGame.DS2, R.drawable.art_ds2, R.string.bonfire_ds2_title, R.string.port_subtitle),
    CoverSpec(SoulsGame.DS3, R.drawable.art_ds3, R.string.bonfire_ds3_title, R.string.port_subtitle_ps4),
)

/** Capa da home que representa o jogo (o DS1 de PC usa a capa do DS1). */
private fun coverIndexOf(game: SoulsGame): Int = when (game) {
    SoulsGame.DS1, SoulsGame.DS1_PC -> 0
    SoulsGame.DS2 -> 1
    SoulsGame.DS3 -> 2
}

/** Linha de estado da capa, a partir do estado real da instalacao (no DS3: dump do PS4 + libbbaot.so). */
@Composable
private fun coverStatus(game: SoulsGame, info: GameInstallInfo?): String = when {
    info?.ready == true -> stringResource(R.string.bonfire_status_ready)
    info?.status == InstallStatus.WRONG_GAME -> stringResource(R.string.bonfire_status_wrong_game)
    game == SoulsGame.DS3 && info?.status == InstallStatus.PARTIAL -> stringResource(R.string.bonfire_status_needs_aot)
    else -> stringResource(R.string.bonfire_status_import)
}

/**
 * Tela principal "Fogueira":
 * - Tres capas (DS1, DS2, DS3) vivas e visiveis: lado a lado na horizontal, empilhadas na vertical (a selecionada
 *   ganha mais altura). A selecionada da um saltozinho, ganha brilho e um contorno; as outras seguem visiveis.
 * - Toque: tocar numa capa seleciona; tocar de novo na capa selecionada inicia. A engrenagem "Ajustes" da capa
 *   selecionada abre as configuracoes daquele jogo num toque.
 * - Controle: LB/RB e D-Pad trocam de capa, A inicia, X abre os ajustes do jogo, Y as conquistas; D-Pad para baixo
 *   leva ao menu (INICIAR/CONFIGURACOES/SAIR) e para cima volta para as capas.
 */
@Composable
fun BonfireScreen(
    selected: SoulsGame,
    installs: Map<SoulsGame, GameInstallInfo>,
    achievements: Map<SoulsGame, AchievementsCatalog>,
    gamepadMode: Boolean,
    gamepadEvents: SharedFlow<GamepadAction>,
    dialogsOpen: Boolean,
    onSelect: (SoulsGame) -> Unit,
    onStart: () -> Unit,
    onProfile: () -> Unit,
    onSettings: () -> Unit,
    onExit: () -> Unit,
) {
    var focus by remember { mutableStateOf(BonfireFocus.COVERS) }
    val cur = coverIndexOf(selected)
    val n = COVERS.size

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
    val driftPhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "drift",
    )

    val tilt by rememberParallaxTilt()
    val density = LocalDensity.current

    val px = (tilt.x + sin(driftPhase) * 0.14f).coerceIn(-1.15f, 1.15f)
    val py = (tilt.y + cos(driftPhase * 0.85f) * 0.10f).coerceIn(-1.15f, 1.15f)

    val bgOffsetX = with(density) { (px * 20.dp.toPx()) }
    val bgOffsetY = with(density) { (py * 12.dp.toPx()) }
    val midOffsetX = with(density) { (px * 9.dp.toPx()) }
    val midOffsetY = with(density) { (py * 5.dp.toPx()) }
    val fgOffsetX = with(density) { (-px * 6.dp.toPx()) }
    val fgOffsetY = with(density) { (-py * 3.5.dp.toPx()) }

    // Estado animado de cada capa: saltozinho, zoom, brilho, opacidade do titulo e peso (altura no retrato)
    val anims = COVERS.mapIndexed { i, _ -> rememberCoverAnim(active = i == cur) }

    // O coletor do controle nao reinicia a cada troca de capa (um reinicio perdia o toque seguinte): le o estado atual
    val curNow by rememberUpdatedState(cur)
    val onSelectNow by rememberUpdatedState(onSelect)
    val onStartNow by rememberUpdatedState(onStart)
    val onProfileNow by rememberUpdatedState(onProfile)
    val onSettingsNow by rememberUpdatedState(onSettings)
    val onExitNow by rememberUpdatedState(onExit)

    fun selectIndex(i: Int) = onSelectNow(COVERS[i].game)
    fun move(delta: Int, wrap: Boolean) {
        val c = curNow
        val next = if (wrap) (c + delta + n) % n else (c + delta).coerceIn(0, n - 1)
        if (next != c) selectIndex(next)
    }
    fun tapCover(i: Int) {
        focus = BonfireFocus.COVERS
        if (i == cur) onStart() else selectIndex(i)
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(BonfireColors.Abyss),
    ) {
        val landscape = maxWidth >= maxHeight
        val compact = minOf(maxWidth, maxHeight) < 420.dp

        // Navegacao completa por controle na Fogueira (no retrato as capas estao empilhadas: cima/baixo tambem as
        // percorrem antes de chegar ao perfil ou ao menu)
        LaunchedEffect(gamepadEvents, dialogsOpen, landscape) {
            gamepadEvents.collect { action ->
                if (dialogsOpen) return@collect
                val onMenu = focus == BonfireFocus.START || focus == BonfireFocus.SETTINGS || focus == BonfireFocus.EXIT
                when (action) {
                    GamepadAction.L1 -> { focus = BonfireFocus.COVERS; move(-1, wrap = true) }
                    GamepadAction.R1 -> { focus = BonfireFocus.COVERS; move(+1, wrap = true) }
                    GamepadAction.Y -> onProfileNow()
                    GamepadAction.X -> onSettingsNow()
                    GamepadAction.START -> onStartNow()
                    GamepadAction.LEFT -> when (focus) {
                        BonfireFocus.COVERS -> move(-1, wrap = false)
                        BonfireFocus.PROFILE -> focus = BonfireFocus.COVERS
                        BonfireFocus.START -> focus = BonfireFocus.EXIT
                        BonfireFocus.SETTINGS -> focus = BonfireFocus.START
                        BonfireFocus.EXIT -> focus = BonfireFocus.SETTINGS
                    }
                    GamepadAction.RIGHT -> when (focus) {
                        BonfireFocus.COVERS -> move(+1, wrap = false)
                        BonfireFocus.PROFILE -> focus = BonfireFocus.COVERS
                        BonfireFocus.START -> focus = BonfireFocus.SETTINGS
                        BonfireFocus.SETTINGS -> focus = BonfireFocus.EXIT
                        BonfireFocus.EXIT -> focus = BonfireFocus.START
                    }
                    GamepadAction.DOWN -> when {
                        focus == BonfireFocus.PROFILE -> focus = BonfireFocus.COVERS
                        focus == BonfireFocus.COVERS && !landscape && curNow < n - 1 -> move(+1, wrap = false)
                        focus == BonfireFocus.COVERS -> focus = BonfireFocus.START
                        else -> Unit
                    }
                    GamepadAction.UP -> when {
                        onMenu -> focus = BonfireFocus.COVERS
                        focus == BonfireFocus.COVERS && !landscape && curNow > 0 -> move(-1, wrap = false)
                        focus == BonfireFocus.COVERS -> focus = BonfireFocus.PROFILE
                        else -> Unit
                    }
                    GamepadAction.CONFIRM -> when (focus) {
                        BonfireFocus.COVERS, BonfireFocus.START -> onStartNow()
                        BonfireFocus.PROFILE -> onProfileNow()
                        BonfireFocus.SETTINGS -> onSettingsNow()
                        BonfireFocus.EXIT -> onExitNow()
                    }
                    GamepadAction.BACK -> {
                        if (focus != BonfireFocus.COVERS) focus = BonfireFocus.COVERS else onExitNow()
                    }
                }
            }
        }

        val coversFocused = gamepadMode && focus == BonfireFocus.COVERS
        // No retrato a capa selecionada ganha mais altura; na horizontal as tres tem a mesma largura
        val weights = anims.map { if (landscape) 1f else it.weight }
        val totalWeight = weights.sum()

        // 1. Camada de fundo: as tres capas bem visiveis; a selecionada salta suavemente para cima e brilha
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                for (i in COVERS.indices) {
                    HalfArtPane(
                        drawableRes = COVERS[i].art,
                        verticalBias = 0f,
                        anim = anims[i],
                        selected = i == cur,
                        focusRing = coversFocused && i == cur,
                        glowPulse = glowPulse,
                        parallaxX = bgOffsetX,
                        parallaxY = bgOffsetY,
                        onClick = { tapCover(i) },
                        modifier = Modifier.weight(weights[i]).fillMaxHeight(),
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                for (i in COVERS.indices) {
                    HalfArtPane(
                        drawableRes = COVERS[i].art,
                        verticalBias = -0.55f,
                        anim = anims[i],
                        selected = i == cur,
                        focusRing = coversFocused && i == cur,
                        glowPulse = glowPulse,
                        parallaxX = bgOffsetX,
                        parallaxY = bgOffsetY,
                        onClick = { tapCover(i) },
                        modifier = Modifier.weight(weights[i]).fillMaxWidth(),
                    )
                }
            }
        }

        // 2. Camada media: vinheta equilibrada + divisorias + halo da fogueira + espada espiral + brasas
        val cuts = (1 until n).map { k -> weights.take(k).sum() / totalWeight }
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.50f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.68f),
                    ),
                    center = Offset(w * 0.5f, h * 0.45f),
                    radius = maxOf(w, h) * 0.68f,
                ),
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Black.copy(alpha = 0.34f),
                        0.22f to Color.Transparent,
                        0.56f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.90f),
                    ),
                ),
            )

            // Divisorias entre as capas
            for (f in cuts) {
                if (landscape) {
                    val divW = 2.5.dp.toPx()
                    val x = w * f
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(x - divW * 0.85f, 0f),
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
                        topLeft = Offset(x - divW * 0.5f, 0f),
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
                        topLeft = Offset(0f, h * f - divH * 0.5f),
                        size = Size(w, divH),
                    )
                }
            }

            // Halo da fogueira
            val pulseAlpha = 0.76f + 0.24f * glowPulse
            val pulseScale = 0.97f + 0.09f * glowPulse
            val fireRadius = (if (landscape) w * 0.23f else w * 0.52f) * pulseScale
            val fireCenter = Offset(w * 0.5f + midOffsetX * 0.5f, h + fireRadius * 0.14f + midOffsetY * 0.4f)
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

            // Espada Espiral
            val swordH = if (landscape) h * 0.20f else h * 0.13f
            val swordBaseY = h - (if (landscape) 64.dp.toPx() else 74.dp.toPx()) + midOffsetY * 0.5f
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

            // Brasas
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

        // 3. Camada frontal: Titulos + Subtitulos (acompanham o saltozinho da capa selecionada). Os tres titulos
        // usam o mesmo tamanho, o maior que faz "DARK SOULS III" caber na capa mais estreita.
        val baseTitle = when {
            landscape && compact -> 25.sp
            landscape -> 36.sp
            else -> 30.sp
        }
        val subSize = if (compact) 14.sp else 18.sp
        val narrowest = if (landscape) maxWidth / n else maxWidth
        val titles = COVERS.map { stringResource(it.title) }
        val subtitles = COVERS.map { stringResource(it.subtitle) }
        val measurer = rememberTextMeasurer()
        val titleSize = remember(narrowest, baseTitle, density, titles) {
            val avail = with(density) { (narrowest - 24.dp - 8.dp).toPx() }
            val widest = titles.maxOf { t ->
                measurer.measure(
                    AnnotatedString(t),
                    style = BonfireTitleStyle.copy(fontSize = baseTitle),
                    maxLines = 1,
                    softWrap = false,
                ).size.width.toFloat()
            }
            if (widest <= avail) baseTitle else (baseTitle.value * avail / widest * 0.98f).sp
        }
        val statusTexts = COVERS.map { coverStatus(it.game, installs[it.game]) }

        val fgModifier = Modifier.graphicsLayer {
            translationX = fgOffsetX
            translationY = fgOffsetY
        }

        if (landscape) {
            Row(
                fgModifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = if (compact) 48.dp else 64.dp),
            ) {
                for (i in COVERS.indices) {
                    TitleBlock(
                        title = titles[i],
                        subtitle = subtitles[i],
                        statusText = statusTexts[i],
                        ready = installs[COVERS[i].game]?.ready == true,
                        active = i == cur,
                        alpha = anims[i].titleAlpha,
                        hopPx = with(density) { anims[i].hop.dp.toPx() } * 0.55f,
                        titleSize = titleSize,
                        subSize = subSize,
                        showKeyHint = gamepadMode,
                        onSettings = onSettings,
                        modifier = Modifier.weight(weights[i]),
                    )
                }
            }
        } else {
            Column(
                fgModifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                for (i in COVERS.indices) {
                    Box(Modifier.weight(weights[i]).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        // A primeira capa fica sob o botao PERFIL: o titulo desce para nao colidir com ele
                        TitleBlock(
                            title = titles[i],
                            subtitle = subtitles[i],
                            statusText = statusTexts[i],
                            ready = installs[COVERS[i].game]?.ready == true,
                            active = i == cur,
                            alpha = anims[i].titleAlpha,
                            hopPx = with(density) { anims[i].hop.dp.toPx() } * 0.45f,
                            titleSize = titleSize,
                            subSize = subSize,
                            showKeyHint = gamepadMode,
                            onSettings = onSettings,
                            modifier = Modifier.padding(top = if (i == 0) (if (compact) 46.dp else 56.dp) else 12.dp),
                        )
                    }
                }
            }
        }

        // 4. Botao compacto de Perfil / Conquistas no topo direito (abre direto no jogo selecionado)
        val curAch = achievements[selected]
        ProfileAchievementButton(
            catalog = curAch,
            focused = gamepadMode && focus == BonfireFocus.PROFILE,
            showKeyHint = gamepadMode,
            onClick = onProfile,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = if (compact) 8.dp else 14.dp, end = if (compact) 10.dp else 16.dp),
        )

        // 5. Menu minimalista na base + legenda de navegacao compacta para modo controle
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(bottom = if (compact) 6.dp else 12.dp, start = 16.dp, end = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (compact) 22.dp else 44.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BonfireMenuItem(
                    text = stringResource(R.string.bonfire_start),
                    emphasize = true,
                    focused = gamepadMode && focus == BonfireFocus.START,
                    onClick = onStart,
                )
                BonfireMenuItem(
                    text = stringResource(R.string.bonfire_settings),
                    emphasize = false,
                    focused = gamepadMode && focus == BonfireFocus.SETTINGS,
                    onClick = onSettings,
                )
                BonfireMenuItem(
                    text = stringResource(R.string.bonfire_exit),
                    emphasize = false,
                    focused = gamepadMode && focus == BonfireFocus.EXIT,
                    onClick = onExit,
                )
            }

            CompactNavLegend(
                visible = gamepadMode,
                hints = listOf(
                    NavHint("LB/RB", stringResource(R.string.nav_hint_game)),
                    NavHint("◀▶▲▼", stringResource(R.string.nav_hint_move)),
                    NavHint("A", stringResource(R.string.nav_hint_select)),
                    NavHint("Y", stringResource(R.string.nav_hint_achievements)),
                    NavHint("X", stringResource(R.string.nav_hint_settings)),
                ),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

private class CoverAnim(
    val hop: Float,
    val scale: Float,
    val lit: Float,
    val titleAlpha: Float,
    val weight: Float,
)

@Composable
private fun rememberCoverAnim(active: Boolean): CoverAnim {
    // Saltozinho elastico para cima ao escolher o jogo (mantem leve elevacao enquanto ativo)
    val hop = remember { Animatable(if (active) -8f else 0f) }
    LaunchedEffect(active) {
        if (active) {
            hop.animateTo(-18f, tween(95, easing = FastOutSlowInEasing))
            hop.animateTo(
                -8f,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
            )
        } else {
            hop.animateTo(0f, tween(160, easing = FastOutSlowInEasing))
        }
    }
    val scale by animateFloatAsState(
        if (active) 1.11f else 1.06f,
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "scale",
    )
    val lit by animateFloatAsState(if (active) 1.0f else 0.0f, tween(140), label = "lit")
    val titleAlpha by animateFloatAsState(if (active) 1.0f else 0.80f, tween(120), label = "title")
    val weight by animateFloatAsState(
        if (active) 1.45f else 1.0f,
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "weight",
    )
    return CoverAnim(hop.value, scale, lit, titleAlpha, weight)
}


@Composable
private fun ProfileAchievementButton(
    catalog: AchievementsCatalog?,
    focused: Boolean,
    showKeyHint: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val borderCol = when {
        focused || pressed -> BonfireColors.Ember
        else -> BonfireColors.StoneBorder.copy(alpha = 0.85f)
    }
    val bgCol = when {
        focused || pressed -> Color(0xE6261910)
        else -> Color(0xBF120E0B)
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgCol, RoundedCornerShape(999.dp))
            .border(if (focused) 1.5.dp else 1.dp, borderCol, RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Person,
            contentDescription = stringResource(R.string.bonfire_profile),
            tint = if (focused) BonfireColors.EmberHover else BonfireColors.Ember,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.bonfire_profile),
            style = BonfireMenuStyle.copy(fontSize = 11.sp, letterSpacing = 1.1.sp),
            color = if (focused) BonfireColors.EmberHover else BonfireColors.Parchment,
            maxLines = 1,
        )
        if (catalog != null && catalog.totalCount > 0) {
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(11.dp)
                    .background(BonfireColors.StoneBorder),
            )
            Icon(
                imageVector = Icons.Filled.EmojiEvents,
                contentDescription = null,
                tint = BonfireColors.Ember,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = "${catalog.unlockedCount}/${catalog.totalCount}",
                color = BonfireColors.WarmText,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        if (showKeyHint) {
            Box(
                modifier = Modifier
                    .background(Color(0xFF281F18), RoundedCornerShape(4.dp))
                    .border(0.5.dp, BonfireColors.StoneBorder, RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = "Y",
                    color = BonfireColors.EmberHover,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun HalfArtPane(
    drawableRes: Int,
    verticalBias: Float,
    anim: CoverAnim,
    selected: Boolean,
    focusRing: Boolean,
    glowPulse: Float,
    parallaxX: Float,
    parallaxY: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lit = anim.lit
    val hopPx = with(LocalDensity.current) { anim.hop.dp.toPx() }
    // Todas as capas ficam vivas e visiveis; a selecionada ganha leve realce de brilho/saturacao e salto para cima
    val filter = remember(lit) {
        val sat = 0.84f + 0.22f * lit
        val bri = 0.80f + 0.24f * lit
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
                    scaleX = anim.scale
                    scaleY = anim.scale
                    translationX = parallaxX
                    translationY = parallaxY + hopPx
                },
        )
        // Brilho quente discreto na borda superior da capa selecionada (reforco visual elegante)
        if (lit > 0.05f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to BonfireColors.Ember.copy(alpha = (if (focusRing) 0.22f else 0.14f) * lit),
                                0.12f to Color.Transparent,
                                0.88f to Color.Transparent,
                                1.0f to BonfireColors.Flame.copy(alpha = 0.16f * lit),
                            ),
                        ),
                    ),
            )
        }
        // Contorno da capa selecionada: discreto no toque; no controle, com foco nas capas, mais forte e pulsando
        if (selected) {
            val ring = if (focusRing) 0.62f + 0.30f * glowPulse else 0.38f
            Box(
                Modifier
                    .fillMaxSize()
                    .border(if (focusRing) 3.dp else 1.5.dp, BonfireColors.Ember.copy(alpha = ring * lit.coerceAtLeast(0.3f))),
            )
            if (focusRing) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(3.dp)
                        .border(
                            6.dp,
                            Brush.verticalGradient(listOf(BonfireColors.Ember.copy(alpha = 0.16f * lit), Color.Transparent)),
                            RectangleShape,
                        ),
                )
            }
        }
    }
}

@Composable
private fun TitleBlock(
    title: String,
    subtitle: String,
    statusText: String,
    ready: Boolean,
    active: Boolean,
    alpha: Float,
    hopPx: Float,
    titleSize: TextUnit,
    subSize: TextUnit,
    showKeyHint: Boolean,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .alpha(alpha)
            .graphicsLayer { translationY = hopPx }
            .padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = BonfireTitleStyle.copy(
                fontSize = titleSize,
                lineHeight = titleSize * 1.05f,
                shadow = Shadow(
                    color = if (active) Color(0xCC3B1800) else Color.Black,
                    offset = Offset(0f, 4f),
                    blurRadius = if (active) 24f else 16f,
                ),
            ),
            color = if (active) BonfireColors.EmberHover else BonfireColors.Parchment,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            style = BonfireSubtitleStyle.copy(
                fontSize = subSize,
                shadow = Shadow(color = Color.Black, offset = Offset(0f, 2f), blurRadius = 10f),
            ),
            color = BonfireColors.WarmText,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (active) "✦ $statusText ✦" else "✦ $statusText",
            style = BonfireSubtitleStyle.copy(
                fontSize = 13.sp,
                shadow = Shadow(color = Color.Black, offset = Offset(0f, 2f), blurRadius = 8f),
            ),
            color = when {
                active && ready -> BonfireColors.EmberHover
                active -> BonfireColors.Parchment
                else -> BonfireColors.Ash
            },
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        // Ajustes do jogo num toque, so na capa selecionada (no controle: X)
        if (active) {
            Spacer(Modifier.height(8.dp))
            CoverSettingsChip(showKeyHint = showKeyHint, onClick = onSettings)
        }
    }
}

@Composable
private fun CoverSettingsChip(showKeyHint: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (pressed) Color(0xE6261910) else Color(0xA6120E0B), RoundedCornerShape(999.dp))
            .border(1.dp, if (pressed) BonfireColors.Ember else BonfireColors.StoneBorder.copy(alpha = 0.85f), RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Settings,
            contentDescription = null,
            tint = BonfireColors.Ember,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = stringResource(R.string.bonfire_cover_settings).uppercase(),
            style = BonfireMenuStyle.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp),
            color = if (pressed) BonfireColors.EmberHover else BonfireColors.Parchment,
            maxLines = 1,
        )
        if (showKeyHint) {
            Box(
                modifier = Modifier
                    .background(Color(0xFF281F18), RoundedCornerShape(4.dp))
                    .border(0.5.dp, BonfireColors.StoneBorder, RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = "X",
                    color = BonfireColors.EmberHover,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}


@Composable
private fun BonfireMenuItem(
    text: String,
    emphasize: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val highlighted = pressed || focused
    val color = when {
        highlighted -> BonfireColors.EmberHover
        emphasize -> BonfireColors.Parchment
        else -> BonfireColors.Ash
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (focused) Color(0xB828190E) else Color.Transparent,
                RoundedCornerShape(8.dp),
            )
            .border(
                width = if (focused) 1.25.dp else 0.dp,
                color = if (focused) BonfireColors.Ember else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = BonfireMenuStyle.copy(
                fontSize = 13.5.sp,
                shadow = Shadow(
                    color = if (highlighted || emphasize) Color(0xAAFF7828) else Color.Black,
                    offset = Offset(0f, 2f),
                    blurRadius = if (highlighted) 16f else 8f,
                ),
            ),
            color = color,
            maxLines = 1,
        )
    }
}
