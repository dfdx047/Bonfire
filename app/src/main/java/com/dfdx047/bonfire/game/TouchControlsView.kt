// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.game

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.dfdx047.bonfire.controls.ActionIcon
import com.dfdx047.bonfire.controls.ControlElement
import com.dfdx047.bonfire.controls.ControlLayout
import com.dfdx047.bonfire.controls.ElementKind
import com.dfdx047.bonfire.controls.LayoutKind
import com.dfdx047.bonfire.controls.PadInput
import com.dfdx047.bonfire.controls.SoulsControls
import com.dfdx047.bonfire.data.ButtonBadge
import com.dfdx047.bonfire.data.ControlStyle
import com.dfdx047.bonfire.data.SoulsGame
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Controles por toque sombrios com icones vetoriais de acao adaptados para Dark Souls 1 e Dark Souls II.
 *
 * Diferencas visuais sutis entre os dois jogos:
 * - Dark Souls 1 (Lordran): ferro escurecido, aro duplo bronze oxidado, rebites cardinais (N/S/L/O),
 *   icones osso/cinza quente e brilho de brasa da Fogueira ao pressionar.
 * - Dark Souls II (Drangleic): aco sombrio azulado, aro duplo prata envelhecida, entalhes diagonais
 *   da coroa de Drangleic, icones prata-cinza frios e brilho etereo ambar-violaceo da Maldicao ao pressionar.
 */
@SuppressLint("ViewConstructor")
class TouchControlsView(context: Context) : View(context) {

    interface Listener {
        fun onPress(element: ControlElement)
        fun onRelease(element: ControlElement)
        fun onStick(right: Boolean, x: Float, y: Float)
        fun onDpad(element: ControlElement, inputs: Set<PadInput>)
        fun onLookTap(element: ControlElement)
    }

    private data class SoulsPalette(
        val fillInner: Int,
        val fillOuter: Int,
        val rimOuter: Int,
        val rimInner: Int,
        val ornament: Int,
        val iconColor: Int,
        val iconShadow: Int,
        val badgeColor: Int,
        val pressedInner: Int,
        val pressedOuter: Int,
        val pressedRim: Int,
        val pressedIcon: Int,
        val estusLiquid: Int,
        val diagonalNotches: Boolean,
    )

    private val paletteDs1 = SoulsPalette(
        fillInner = Color.rgb(32, 23, 18),
        fillOuter = Color.rgb(12, 9, 7),
        rimOuter = Color.rgb(152, 114, 74),
        rimInner = Color.rgb(58, 40, 26),
        ornament = Color.rgb(198, 152, 98),
        iconColor = Color.rgb(228, 210, 184),
        iconShadow = Color.rgb(8, 5, 4),
        badgeColor = Color.rgb(206, 152, 92),
        pressedInner = Color.rgb(218, 96, 30),
        pressedOuter = Color.rgb(74, 24, 8),
        pressedRim = Color.rgb(255, 184, 96),
        pressedIcon = Color.rgb(255, 244, 224),
        estusLiquid = Color.rgb(238, 150, 40),
        diagonalNotches = false,
    )

    private val paletteDs2 = SoulsPalette(
        fillInner = Color.rgb(25, 30, 39),
        fillOuter = Color.rgb(9, 11, 16),
        rimOuter = Color.rgb(128, 141, 158),
        rimInner = Color.rgb(42, 49, 62),
        ornament = Color.rgb(186, 174, 142),
        iconColor = Color.rgb(214, 222, 234),
        iconShadow = Color.rgb(4, 6, 10),
        badgeColor = Color.rgb(168, 178, 198),
        pressedInner = Color.rgb(124, 96, 184),
        pressedOuter = Color.rgb(46, 32, 74),
        pressedRim = Color.rgb(212, 194, 245),
        pressedIcon = Color.rgb(245, 244, 255),
        estusLiquid = Color.rgb(226, 168, 68),
        diagonalNotches = true,
    )

    var listener: Listener? = null

    var game: SoulsGame = SoulsGame.DS1
        set(value) {
            if (field == value) return
            field = value
            markStaticDirty()
        }

    var layout: ControlLayout = SoulsControls.defaultGameplay()
        set(value) {
            field = value
            releaseAll()
            markStaticDirty()
        }

    var style: ControlStyle = ControlStyle.SOULS
        set(value) {
            if (field == value) return
            field = value
            markStaticDirty()
        }

    var badge: ButtonBadge = ButtonBadge.XBOX
        set(value) {
            if (field == value) return
            field = value
            markStaticDirty()
        }

    var globalOpacity: Float = 0.78f
        set(value) {
            val clamped = value.coerceIn(0.1f, 1f)
            if (field == clamped) return
            field = clamped
            markStaticDirty()
        }

    var globalScale: Float = 1.0f
        set(value) {
            val clamped = value.coerceIn(0.5f, 1.6f)
            if (field == clamped) return
            field = clamped
            markStaticDirty()
        }

    var cameraDeltaMode: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            markStaticDirty()
        }
    var cameraSensitivity: Float = 1.0f
    var hapticsEnabled: Boolean = true

    private fun isElementActiveVisible(el: ControlElement): Boolean {
        if (!el.visible) return false
        if (cameraDeltaMode && el.kind == ElementKind.STICK && el.id == "rstick") return false
        return true
    }

    private val palette: SoulsPalette get() = if (game == SoulsGame.DS2) paletteDs2 else paletteDs1
    private val density: Float get() = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private data class ActivePointer(
        val element: ControlElement,
        var startX: Float,
        var startY: Float,
        var lastX: Float,
        var lastY: Float,
        var curX: Float,
        var curY: Float,
        val downTime: Long,
        var lastMoveTime: Long = downTime,
        var lookVelX: Float = 0f,
        var lookVelY: Float = 0f,
        var moved: Boolean = false,
        var dpadInputs: Set<PadInput> = emptySet(),
    )

    private val active = HashMap<Int, ActivePointer>()
    private val stickPos = HashMap<String, Pair<Float, Float>>()
    private val lastDrawnStickPos = HashMap<String, Pair<Float, Float>>()
    private var lastStickInvalidateMs: Long = 0L
    private val lookIdleStop = Runnable {
        if (active.values.any { it.element.kind == ElementKind.LOOK }) {
            listener?.onStick(true, 0f, 0f)
        }
    }

    private fun markStaticDirty() {
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(lookIdleStop)
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val rectF = RectF()
    private val path = Path()

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    fun releaseAll() {
        val snapshot = active.values.toList()
        active.clear()
        stickPos.clear()
        for (p in snapshot) {
            when (p.element.kind) {
                ElementKind.BUTTON -> listener?.onRelease(p.element)
                ElementKind.STICK -> listener?.onStick(p.element.id == "rstick", 0f, 0f)
                ElementKind.LOOK -> listener?.onStick(true, 0f, 0f)
                ElementKind.DPAD -> if (p.dpadInputs.isNotEmpty()) listener?.onDpad(p.element, emptySet())
            }
        }
        invalidate()
    }

    private fun centerOf(el: ControlElement): Pair<Float, Float> {
        val rawX = el.x * width
        val rawY = el.y * height
        if (width <= 0 || height <= 0 || el.kind == ElementKind.LOOK) return rawX to rawY
        val r = radiusOf(el)
        val (hw, hh) = if (isMenuPill(el)) menuPillHalfSize(el, r) else (r to r)
        val pad = dp(4f)
        val minX = (hw + pad).coerceAtMost(width * 0.5f)
        val minY = (hh + pad).coerceAtMost(height * 0.5f)
        return rawX.coerceIn(minX, (width - minX).coerceAtLeast(minX)) to
            rawY.coerceIn(minY, (height - minY).coerceAtLeast(minY))
    }

    private fun radiusOf(el: ControlElement): Float {
        val s = if (el.kind == ElementKind.LOOK) 1f else globalScale
        return dp(el.sizeDp * s) * 0.5f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val pressedIds = if (active.isEmpty()) emptySet() else active.values.mapTo(HashSet()) { it.element.id }

        for (el in layout.elements) {
            if (!isElementActiveVisible(el) || el.kind == ElementKind.LOOK) continue
            val isPressed = el.id in pressedIds
            val (cx, cy) = centerOf(el)
            val r = radiusOf(el)
            val alpha = (el.opacity * globalOpacity * 255f).toInt().coerceIn(22, 255)

            when (el.kind) {
                ElementKind.BUTTON -> drawButton(canvas, el, cx, cy, r, alpha, pressed = isPressed)
                ElementKind.STICK -> {
                    drawStickBase(canvas, cx, cy, r, alpha, pressed = isPressed)
                    drawStickKnob(canvas, el, cx, cy, r, alpha, pressed = isPressed)
                }
                ElementKind.DPAD -> drawDpad(canvas, el, cx, cy, r, alpha, pressed = isPressed)
                ElementKind.LOOK -> Unit
            }
        }
    }

    private fun drawDarkMedallion(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        alpha: Int,
        pressed: Boolean,
        ornate: Boolean = true,
    ) {
        val p = palette
        val innerC = withAlpha(if (pressed) p.pressedInner else p.fillInner, (alpha * (if (pressed) 0.90f else 0.78f)).toInt())
        val outerC = withAlpha(if (pressed) p.pressedOuter else p.fillOuter, (alpha * (if (pressed) 0.94f else 0.88f)).toInt())

        // Sombra externa sutil para destaque em fundos claros ou escuros
        fillPaint.shader = null
        fillPaint.color = Color.argb((alpha * 0.45f).toInt(), 0, 0, 0)
        canvas.drawCircle(cx, cy + dp(1.5f), r + dp(1.5f), fillPaint)

        // Disco radial sombrio forjado
        fillPaint.shader = RadialGradient(
            cx,
            cy - r * 0.18f,
            r * 1.05f,
            innerC,
            outerC,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r, fillPaint)
        fillPaint.shader = null

        // Aro interno rebaixado
        strokePaint.strokeWidth = dp(1.1f)
        strokePaint.color = withAlpha(if (pressed) p.pressedRim else p.rimInner, (alpha * 0.85f).toInt())
        canvas.drawCircle(cx, cy, r - dp(3.2f), strokePaint)

        // Aro metalico externo principal
        strokePaint.strokeWidth = dp(if (pressed) 2.2f else 1.5f)
        strokePaint.color = withAlpha(if (pressed) p.pressedRim else p.rimOuter, alpha)
        canvas.drawCircle(cx, cy, r - strokePaint.strokeWidth * 0.5f, strokePaint)

        if (ornate && r >= dp(20f)) {
            // Diferenca sutil entre DS1 (rebites cardinais de ferro forjado) e DS2 (entalhes diagonais de Drangleic)
            val ornColor = withAlpha(if (pressed) p.pressedRim else p.ornament, (alpha * 0.82f).toInt())
            if (p.diagonalNotches) {
                strokePaint.strokeWidth = dp(1.3f)
                strokePaint.color = ornColor
                for (deg in intArrayOf(45, 135, 225, 315)) {
                    val rad = Math.toRadians(deg.toDouble())
                    val x1 = cx + cos(rad).toFloat() * (r - dp(4.5f))
                    val y1 = cy + sin(rad).toFloat() * (r - dp(4.5f))
                    val x2 = cx + cos(rad).toFloat() * (r - dp(1.2f))
                    val y2 = cy + sin(rad).toFloat() * (r - dp(1.2f))
                    canvas.drawLine(x1, y1, x2, y2, strokePaint)
                }
            } else {
                fillPaint.color = ornColor
                val studR = dp(1.3f)
                for (deg in intArrayOf(0, 90, 180, 270)) {
                    val rad = Math.toRadians(deg.toDouble())
                    val sx = cx + cos(rad).toFloat() * (r - dp(2.4f))
                    val sy = cy + sin(rad).toFloat() * (r - dp(2.4f))
                    canvas.drawCircle(sx, sy, studR, fillPaint)
                }
            }
        }
    }

    private fun isMenuLayout(): Boolean = layout.kind == LayoutKind.MENU

    private fun isMenuPill(el: ControlElement): Boolean {
        if (el.kind != ElementKind.BUTTON) return false
        val first = el.inputs.firstOrNull() ?: return false
        // DS3: touchpad e OPTIONS sao pilulas em todos os layouts (como os botoes largos do DualShock 4)
        if (game == SoulsGame.DS3 && (first == PadInput.BACK || first == PadInput.START)) return true
        if (!isMenuLayout()) return false
        return first == PadInput.LB || first == PadInput.RB ||
            first == PadInput.LT || first == PadInput.RT ||
            first == PadInput.BACK || first == PadInput.START
    }

    private fun menuPillTextSize(hh: Float): Float = (hh * 0.82f).coerceIn(dp(9.5f), dp(13.5f))

    /** Meia largura e meia altura da pilula; a largura cresce com o rotulo (TOUCHPAD, OPTIONS no DS3). */
    private fun menuPillHalfSize(el: ControlElement, r: Float): Pair<Float, Float> {
        val hh = r * 0.78f
        var hw = r * 1.52f
        if (game == SoulsGame.DS3) {
            badgePaint.textSize = menuPillTextSize(hh)
            hw = maxOf(hw, badgePaint.measureText(menuPillLabel(el)) * 0.5f + hh * 0.7f)
        }
        return hw to hh
    }

    private fun menuPillLabel(el: ControlElement): String {
        val first = el.inputs.firstOrNull()
        val sym = first?.let { symbolFor(it, if (style.iconic) badgeAsStyle() else style) } ?: el.label
        if (game == SoulsGame.DS3 && (first == PadInput.BACK || first == PadInput.START)) return sym
        return when (first) {
            PadInput.LT -> "« $sym"
            PadInput.LB -> "◀ $sym"
            PadInput.RB -> "$sym ▶"
            PadInput.RT -> "$sym »"
            PadInput.BACK -> "? $sym"
            PadInput.START -> "☰ $sym"
            else -> sym
        }
    }

    private fun drawMenuPillButton(
        canvas: Canvas,
        el: ControlElement,
        cx: Float,
        cy: Float,
        r: Float,
        alpha: Int,
        pressed: Boolean,
    ) {
        val p = palette
        val (hw, hh) = menuPillHalfSize(el, r)
        val corner = hh
        rectF.set(cx - hw, cy - hh, cx + hw, cy + hh)

        fillPaint.shader = null
        fillPaint.color = withAlpha(
            if (pressed) p.pressedInner else p.fillOuter,
            (alpha * (if (pressed) 0.88f else 0.64f)).toInt(),
        )
        canvas.drawRoundRect(rectF, corner, corner, fillPaint)

        strokePaint.strokeWidth = dp(if (pressed) 1.6f else 1.0f)
        strokePaint.color = withAlpha(
            if (pressed) p.pressedRim else p.rimOuter,
            (alpha * (if (pressed) 0.96f else 0.74f)).toInt(),
        )
        canvas.drawRoundRect(rectF, corner, corner, strokePaint)

        val label = menuPillLabel(el)
        badgePaint.color = withAlpha(if (pressed) p.pressedIcon else p.iconColor, if (pressed) 255 else (alpha * 0.92f).toInt())
        badgePaint.textSize = menuPillTextSize(hh)
        val fm = badgePaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(label, cx, baseline, badgePaint)
    }

    private fun badgeAsStyle(): ControlStyle = when (badge) {
        ButtonBadge.PLAYSTATION -> ControlStyle.PLAYSTATION
        ButtonBadge.NINTENDO -> ControlStyle.NINTENDO
        else -> ControlStyle.XBOX
    }

    private fun drawMenuCircleButton(
        canvas: Canvas,
        el: ControlElement,
        cx: Float,
        cy: Float,
        r: Float,
        alpha: Int,
        pressed: Boolean,
    ) {
        val p = palette
        val isConfirm = el.inputs.contains(PadInput.A)
        val fillColor = when {
            pressed -> p.pressedInner
            isConfirm -> p.fillInner
            else -> p.fillOuter
        }
        val rimColor = when {
            pressed -> p.pressedRim
            isConfirm -> p.ornament
            else -> p.rimOuter
        }

        // Fundo glass minimalista sem ornamentos pesados (estilo jogo real de Android)
        fillPaint.shader = null
        fillPaint.color = Color.argb((alpha * 0.30f).toInt(), 0, 0, 0)
        canvas.drawCircle(cx, cy + dp(1.2f), r + dp(0.8f), fillPaint)

        fillPaint.color = withAlpha(fillColor, (alpha * (if (pressed) 0.90f else if (isConfirm) 0.74f else 0.62f)).toInt())
        canvas.drawCircle(cx, cy, r, fillPaint)

        strokePaint.strokeWidth = dp(if (pressed) 1.8f else if (isConfirm) 1.4f else 1.05f)
        strokePaint.color = withAlpha(rimColor, (alpha * (if (pressed || isConfirm) 0.94f else 0.74f)).toInt())
        canvas.drawCircle(cx, cy, r - strokePaint.strokeWidth * 0.5f, strokePaint)

        val resolvedIcon = if (el.icon != ActionIcon.NONE) el.icon else SoulsControls.inferIcon(el.inputs)
        val useIcon = style.iconic && resolvedIcon != ActionIcon.NONE
        val badgeText = badgeFor(el)
        val hasBadge = badgeText != null

        if (useIcon) {
            val iconCy = if (hasBadge && r >= dp(18f)) cy - r * 0.14f else cy
            val iconR = r * if (hasBadge && r >= dp(18f)) 0.44f else 0.50f
            val fgColor = withAlpha(if (pressed) p.pressedIcon else p.iconColor, if (pressed) 255 else alpha)
            drawActionIcon(canvas, resolvedIcon, cx, iconCy, iconR, fgColor, shadowOnly = false, alpha = if (pressed) 255 else alpha)
            if (hasBadge) {
                badgePaint.color = withAlpha(if (pressed) p.pressedIcon else p.badgeColor, (alpha * 0.88f).toInt())
                badgePaint.textSize = (r * 0.31f).coerceIn(dp(7.5f), dp(11f))
                canvas.drawText(badgeText!!, cx, cy + r * 0.68f, badgePaint)
            }
        } else {
            val primaryText = labelFor(el)
            textPaint.color = withAlpha(if (pressed) p.pressedIcon else p.iconColor, if (pressed) 255 else alpha)
            textPaint.textSize = (r * if (primaryText.length <= 2) 0.72f else 0.44f).coerceIn(dp(10f), dp(20f))
            val fm = textPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(primaryText, cx, baseline, textPaint)
        }
    }

    private fun drawButton(
        canvas: Canvas,
        el: ControlElement,
        cx: Float,
        cy: Float,
        r: Float,
        alpha: Int,
        pressed: Boolean,
    ) {
        if (isMenuPill(el)) {
            drawMenuPillButton(canvas, el, cx, cy, r, alpha, pressed)
            return
        }
        if (isMenuLayout()) {
            drawMenuCircleButton(canvas, el, cx, cy, r, alpha, pressed)
            return
        }
        val p = palette
        val resolvedIcon = if (el.icon != ActionIcon.NONE) el.icon else SoulsControls.inferIcon(el.inputs)
        val useIcon = style.iconic && resolvedIcon != ActionIcon.NONE

        drawDarkMedallion(canvas, cx, cy, r, alpha, pressed, ornate = style != ControlStyle.MINIMAL)

        val badgeText = badgeFor(el)
        val hasBadge = badgeText != null

        if (useIcon) {
            val iconCy = if (hasBadge && r >= dp(22f)) cy - r * 0.12f else cy
            val iconR = r * if (hasBadge && r >= dp(22f)) 0.48f else 0.54f
            val fgColor = withAlpha(if (pressed) p.pressedIcon else p.iconColor, if (pressed) 255 else alpha)
            val shColor = withAlpha(p.iconShadow, (alpha * 0.72f).toInt())

            // Sombra sutil do icone
            drawActionIcon(canvas, resolvedIcon, cx, iconCy + dp(1.1f), iconR, shColor, shadowOnly = true, alpha = alpha)
            // Icone principal
            drawActionIcon(canvas, resolvedIcon, cx, iconCy, iconR, fgColor, shadowOnly = false, alpha = if (pressed) 255 else alpha)

            if (hasBadge) {
                badgePaint.color = withAlpha(if (pressed) p.pressedIcon else p.badgeColor, (alpha * 0.90f).toInt())
                badgePaint.textSize = (r * 0.30f).coerceIn(dp(7.5f), dp(11.5f))
                canvas.drawText(badgeText!!, cx, cy + r * 0.70f, badgePaint)
            }
        } else {
            val primaryText = labelFor(el)
            textPaint.color = withAlpha(if (pressed) p.pressedIcon else p.iconColor, if (pressed) 255 else alpha)
            textPaint.textSize = (r * if (primaryText.length <= 2) 0.72f else 0.44f).coerceIn(dp(10f), dp(22f))
            val fm = textPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(primaryText, cx, baseline, textPaint)
        }
    }

    private fun drawActionIcon(
        canvas: Canvas,
        icon: ActionIcon,
        cx: Float,
        cy: Float,
        s: Float,
        color: Int,
        shadowOnly: Boolean,
        alpha: Int,
    ) {
        iconFillPaint.color = color
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = (s * 0.14f).coerceIn(dp(1.2f), dp(2.4f))

        when (icon) {
            ActionIcon.LIGHT_ATTACK -> {
                // Espada reta diagonal (RB — ataque leve)
                path.reset()
                path.moveTo(cx + s * 0.72f, cy - s * 0.72f) // ponta
                path.lineTo(cx + s * 0.42f, cy - s * 0.60f)
                path.lineTo(cx - s * 0.30f, cy + s * 0.12f)
                path.lineTo(cx - s * 0.12f, cy + s * 0.30f)
                path.lineTo(cx + s * 0.60f, cy - s * 0.42f)
                path.close()
                canvas.drawPath(path, iconFillPaint)
                // Guarda-mao
                canvas.drawLine(cx - s * 0.52f, cy - s * 0.06f, cx + s * 0.06f, cy + s * 0.52f, iconStrokePaint)
                // Empunhadura + pomo
                canvas.drawLine(cx - s * 0.24f, cy + s * 0.24f, cx - s * 0.58f, cy + s * 0.58f, iconStrokePaint)
                canvas.drawCircle(cx - s * 0.62f, cy + s * 0.62f, s * 0.12f, iconFillPaint)
            }

            ActionIcon.HEAVY_ATTACK -> {
                // Espada larga + arco de golpe pesado (RT — ataque forte)
                path.reset()
                path.moveTo(cx + s * 0.70f, cy - s * 0.72f)
                path.lineTo(cx + s * 0.26f, cy - s * 0.58f)
                path.lineTo(cx - s * 0.34f, cy + s * 0.06f)
                path.lineTo(cx - s * 0.06f, cy + s * 0.34f)
                path.lineTo(cx + s * 0.58f, cy - s * 0.26f)
                path.close()
                canvas.drawPath(path, iconFillPaint)
                canvas.drawLine(cx - s * 0.54f, cy - s * 0.08f, cx + s * 0.08f, cy + s * 0.54f, iconStrokePaint)
                canvas.drawLine(cx - s * 0.22f, cy + s * 0.22f, cx - s * 0.56f, cy + s * 0.56f, iconStrokePaint)
                // Arco de corte pesado
                rectF.set(cx - s * 0.85f, cy - s * 0.85f, cx + s * 0.85f, cy + s * 0.85f)
                iconStrokePaint.strokeWidth = (s * 0.12f).coerceIn(dp(1.1f), dp(2.0f))
                canvas.drawArc(rectF, -10f, 85f, false, iconStrokePaint)
            }

            ActionIcon.SHIELD_GUARD -> {
                // Escudo gotico (LB — defesa)
                path.reset()
                path.moveTo(cx, cy - s * 0.78f)
                path.lineTo(cx + s * 0.66f, cy - s * 0.52f)
                path.quadTo(cx + s * 0.64f, cy + s * 0.32f, cx, cy + s * 0.82f)
                path.quadTo(cx - s * 0.64f, cy + s * 0.32f, cx - s * 0.66f, cy - s * 0.52f)
                path.close()
                canvas.drawPath(path, iconStrokePaint)
                // Nervura central e travessa do escudo
                canvas.drawLine(cx, cy - s * 0.66f, cx, cy + s * 0.68f, iconStrokePaint)
                canvas.drawLine(cx - s * 0.44f, cy - s * 0.16f, cx + s * 0.44f, cy - s * 0.16f, iconStrokePaint)
            }

            ActionIcon.PARRY -> {
                // Broquel circular + arco de deflexao (LT — aparar / parry)
                canvas.drawCircle(cx - s * 0.14f, cy + s * 0.10f, s * 0.44f, iconStrokePaint)
                canvas.drawCircle(cx - s * 0.14f, cy + s * 0.10f, s * 0.14f, iconFillPaint)
                // Arco de contra-ataque/deflexao
                rectF.set(cx - s * 0.64f, cy - s * 0.78f, cx + s * 0.78f, cy + s * 0.64f)
                canvas.drawArc(rectF, -75f, 95f, false, iconStrokePaint)
                // Ponta de seta do desvio
                path.reset()
                path.moveTo(cx + s * 0.68f, cy - s * 0.52f)
                path.lineTo(cx + s * 0.36f, cy - s * 0.64f)
                path.lineTo(cx + s * 0.52f, cy - s * 0.32f)
                path.close()
                canvas.drawPath(path, iconFillPaint)
            }

            ActionIcon.ESTUS -> {
                // Frasco de Estus com liquido dourado (X — usar item / Estus)
                if (!shadowOnly) {
                    // Liquido incandescente dentro do frasco
                    iconFillPaint.color = withAlpha(palette.estusLiquid, (alpha * 0.92f).toInt())
                    path.reset()
                    path.moveTo(cx - s * 0.44f, cy + s * 0.08f)
                    path.lineTo(cx + s * 0.44f, cy + s * 0.08f)
                    path.lineTo(cx + s * 0.36f, cy + s * 0.66f)
                    path.lineTo(cx - s * 0.36f, cy + s * 0.66f)
                    path.close()
                    canvas.drawPath(path, iconFillPaint)
                    iconFillPaint.color = color
                }
                // Contorno do frasco de Estus
                path.reset()
                path.moveTo(cx - s * 0.22f, cy - s * 0.78f) // boca
                path.lineTo(cx + s * 0.22f, cy - s * 0.78f)
                path.lineTo(cx + s * 0.16f, cy - s * 0.40f) // gargalo
                path.lineTo(cx + s * 0.54f, cy - s * 0.06f) // ombro
                path.lineTo(cx + s * 0.42f, cy + s * 0.72f) // base
                path.lineTo(cx - s * 0.42f, cy + s * 0.72f)
                path.lineTo(cx - s * 0.54f, cy - s * 0.06f)
                path.lineTo(cx - s * 0.16f, cy - s * 0.40f)
                path.close()
                canvas.drawPath(path, iconStrokePaint)
                // Rolha superior
                canvas.drawLine(cx - s * 0.28f, cy - s * 0.78f, cx + s * 0.28f, cy - s * 0.78f, iconStrokePaint)
            }

            ActionIcon.TWO_HAND -> {
                // Espadas cruzadas (Y — empunhadura em duas maos)
                canvas.drawLine(cx - s * 0.56f, cy + s * 0.56f, cx + s * 0.58f, cy - s * 0.58f, iconStrokePaint)
                canvas.drawLine(cx + s * 0.56f, cy + s * 0.56f, cx - s * 0.58f, cy - s * 0.58f, iconStrokePaint)
                // Guardas das duas espadas
                canvas.drawLine(cx - s * 0.50f, cy + s * 0.14f, cx - s * 0.14f, cy + s * 0.50f, iconStrokePaint)
                canvas.drawLine(cx + s * 0.50f, cy + s * 0.14f, cx + s * 0.14f, cy + s * 0.50f, iconStrokePaint)
                // Pontas afiadas
                canvas.drawCircle(cx, cy, s * 0.11f, iconFillPaint)
            }

            ActionIcon.ROLL_DODGE -> {
                // Espiral de rolamento / esquiva (B — rolar / correr)
                rectF.set(cx - s * 0.62f, cy - s * 0.62f, cx + s * 0.62f, cy + s * 0.62f)
                canvas.drawArc(rectF, -155f, 240f, false, iconStrokePaint)
                // Seta do impulso
                path.reset()
                path.moveTo(cx + s * 0.36f, cy + s * 0.66f)
                path.lineTo(cx + s * 0.04f, cy + s * 0.38f)
                path.lineTo(cx + s * 0.02f, cy + s * 0.76f)
                path.close()
                canvas.drawPath(path, iconFillPaint)
                // Linhas de velocidade
                canvas.drawLine(cx - s * 0.30f, cy - s * 0.04f, cx + s * 0.22f, cy - s * 0.04f, iconStrokePaint)
                canvas.drawLine(cx - s * 0.18f, cy + s * 0.20f, cx + s * 0.16f, cy + s * 0.20f, iconStrokePaint)
            }

            ActionIcon.INTERACT -> {
                // Chama / Espada da Fogueira (A — interagir / confirmar)
                path.reset()
                path.moveTo(cx, cy - s * 0.78f)
                path.quadTo(cx + s * 0.42f, cy - s * 0.20f, cx + s * 0.36f, cy + s * 0.24f)
                path.quadTo(cx + s * 0.24f, cy + s * 0.62f, cx, cy + s * 0.72f)
                path.quadTo(cx - s * 0.24f, cy + s * 0.62f, cx - s * 0.36f, cy + s * 0.24f)
                path.quadTo(cx - s * 0.42f, cy - s * 0.20f, cx, cy - s * 0.78f)
                path.close()
                canvas.drawPath(path, iconStrokePaint)
                // Nucleo interno da chama
                path.reset()
                path.moveTo(cx, cy - s * 0.30f)
                path.lineTo(cx + s * 0.16f, cy + s * 0.22f)
                path.lineTo(cx, cy + s * 0.50f)
                path.lineTo(cx - s * 0.16f, cy + s * 0.22f)
                path.close()
                canvas.drawPath(path, iconFillPaint)
            }

            ActionIcon.LOCK_ON -> {
                // Mira gotica em losango (R3 — travar alvo)
                path.reset()
                path.moveTo(cx, cy - s * 0.68f)
                path.lineTo(cx + s * 0.68f, cy)
                path.lineTo(cx, cy + s * 0.68f)
                path.lineTo(cx - s * 0.68f, cy)
                path.close()
                canvas.drawPath(path, iconStrokePaint)
                canvas.drawCircle(cx, cy, s * 0.19f, iconFillPaint)
                // Tracos de mira
                canvas.drawLine(cx, cy - s * 0.84f, cx, cy - s * 0.52f, iconStrokePaint)
                canvas.drawLine(cx, cy + s * 0.52f, cx, cy + s * 0.84f, iconStrokePaint)
                canvas.drawLine(cx - s * 0.84f, cy, cx - s * 0.52f, cy, iconStrokePaint)
                canvas.drawLine(cx + s * 0.52f, cy, cx + s * 0.84f, cy, iconStrokePaint)
            }

            ActionIcon.JUMP_L3 -> {
                // Chevron duplo ascendente (L3 — salto)
                path.reset()
                path.moveTo(cx - s * 0.46f, cy + s * 0.08f)
                path.lineTo(cx, cy - s * 0.44f)
                path.lineTo(cx + s * 0.46f, cy + s * 0.08f)
                canvas.drawPath(path, iconStrokePaint)
                path.reset()
                path.moveTo(cx - s * 0.38f, cy + s * 0.48f)
                path.lineTo(cx, cy + s * 0.04f)
                path.lineTo(cx + s * 0.38f, cy + s * 0.48f)
                canvas.drawPath(path, iconStrokePaint)
            }

            ActionIcon.GESTURE_BACK -> {
                // Emblema de gestos / pergaminho (BACK)
                rectF.set(cx - s * 0.54f, cy - s * 0.36f, cx + s * 0.22f, cy + s * 0.40f)
                canvas.drawRoundRect(rectF, dp(2f), dp(2f), iconStrokePaint)
                rectF.set(cx - s * 0.22f, cy - s * 0.52f, cx + s * 0.54f, cy + s * 0.24f)
                canvas.drawRoundRect(rectF, dp(2f), dp(2f), iconStrokePaint)
            }

            ActionIcon.MENU_START -> {
                // Linhas goticas de menu (START)
                canvas.drawLine(cx - s * 0.52f, cy - s * 0.36f, cx + s * 0.52f, cy - s * 0.36f, iconStrokePaint)
                canvas.drawLine(cx - s * 0.52f, cy, cx + s * 0.52f, cy, iconStrokePaint)
                canvas.drawLine(cx - s * 0.52f, cy + s * 0.36f, cx + s * 0.52f, cy + s * 0.36f, iconStrokePaint)
            }

            ActionIcon.MENU_CONFIRM -> {
                // Check minimalista (A — confirmar)
                path.reset()
                path.moveTo(cx - s * 0.56f, cy + s * 0.04f)
                path.lineTo(cx - s * 0.14f, cy + s * 0.48f)
                path.lineTo(cx + s * 0.62f, cy - s * 0.42f)
                canvas.drawPath(path, iconStrokePaint)
            }

            ActionIcon.MENU_BACK -> {
                // Seta curva de retorno (B — voltar / fechar)
                path.reset()
                path.moveTo(cx - s * 0.16f, cy - s * 0.52f)
                path.lineTo(cx - s * 0.58f, cy - s * 0.14f)
                path.lineTo(cx - s * 0.16f, cy + s * 0.24f)
                canvas.drawPath(path, iconStrokePaint)
                path.reset()
                path.moveTo(cx - s * 0.52f, cy - s * 0.14f)
                path.lineTo(cx + s * 0.24f, cy - s * 0.14f)
                path.quadTo(cx + s * 0.60f, cy - s * 0.14f, cx + s * 0.60f, cy + s * 0.20f)
                path.quadTo(cx + s * 0.60f, cy + s * 0.50f, cx + s * 0.20f, cy + s * 0.50f)
                path.lineTo(cx - s * 0.08f, cy + s * 0.50f)
                canvas.drawPath(path, iconStrokePaint)
            }

            ActionIcon.MENU_OPTION -> {
                // Losango com ponto central (X — opcoes / remover)
                path.reset()
                path.moveTo(cx, cy - s * 0.60f)
                path.lineTo(cx + s * 0.60f, cy)
                path.lineTo(cx, cy + s * 0.60f)
                path.lineTo(cx - s * 0.60f, cy)
                path.close()
                canvas.drawPath(path, iconStrokePaint)
                canvas.drawCircle(cx, cy, s * 0.15f, iconFillPaint)
            }

            ActionIcon.MENU_SWITCH -> {
                // Setas opostas horizontais (Y — alternar visualizacao)
                canvas.drawLine(cx - s * 0.56f, cy - s * 0.22f, cx + s * 0.52f, cy - s * 0.22f, iconStrokePaint)
                canvas.drawLine(cx + s * 0.24f, cy - s * 0.48f, cx + s * 0.54f, cy - s * 0.22f, iconStrokePaint)
                canvas.drawLine(cx + s * 0.24f, cy + s * 0.04f, cx + s * 0.54f, cy - s * 0.22f, iconStrokePaint)
                canvas.drawLine(cx + s * 0.56f, cy + s * 0.26f, cx - s * 0.52f, cy + s * 0.26f, iconStrokePaint)
                canvas.drawLine(cx - s * 0.24f, cy, cx - s * 0.54f, cy + s * 0.26f, iconStrokePaint)
                canvas.drawLine(cx - s * 0.24f, cy + s * 0.52f, cx - s * 0.54f, cy + s * 0.26f, iconStrokePaint)
            }

            ActionIcon.MENU_TAB_PREV, ActionIcon.MENU_PAGE_PREV -> {
                path.reset()
                path.moveTo(cx + s * 0.24f, cy - s * 0.46f)
                path.lineTo(cx - s * 0.28f, cy)
                path.lineTo(cx + s * 0.24f, cy + s * 0.46f)
                canvas.drawPath(path, iconStrokePaint)
            }

            ActionIcon.MENU_TAB_NEXT, ActionIcon.MENU_PAGE_NEXT -> {
                path.reset()
                path.moveTo(cx - s * 0.24f, cy - s * 0.46f)
                path.lineTo(cx + s * 0.28f, cy)
                path.lineTo(cx - s * 0.24f, cy + s * 0.46f)
                canvas.drawPath(path, iconStrokePaint)
            }

            ActionIcon.TOUCHPAD -> {
                // Touchpad do DualShock 4: retangulo largo com a divisao central
                rectF.set(cx - s * 0.62f, cy - s * 0.36f, cx + s * 0.62f, cy + s * 0.36f)
                canvas.drawRoundRect(rectF, s * 0.16f, s * 0.16f, iconStrokePaint)
                canvas.drawLine(cx, cy - s * 0.36f, cx, cy - s * 0.12f, iconStrokePaint)
            }

            ActionIcon.MENU_HELP -> {
                badgePaint.color = color
                badgePaint.textSize = (s * 1.45f).coerceIn(dp(11f), dp(20f))
                val fm = badgePaint.fontMetrics
                canvas.drawText("?", cx, cy - (fm.ascent + fm.descent) * 0.5f, badgePaint)
            }

            ActionIcon.NONE -> Unit
        }
    }

    private fun drawStickBase(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        alpha: Int,
        pressed: Boolean,
    ) {
        val p = palette
        // Base escura do analogico com graduacoes discretas
        fillPaint.shader = RadialGradient(
            cx,
            cy,
            r,
            withAlpha(p.fillInner, (alpha * 0.42f).toInt()),
            withAlpha(p.fillOuter, (alpha * 0.62f).toInt()),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r, fillPaint)
        fillPaint.shader = null

        strokePaint.strokeWidth = dp(1.4f)
        strokePaint.color = withAlpha(if (pressed) p.pressedRim else p.rimOuter, (alpha * 0.72f).toInt())
        canvas.drawCircle(cx, cy, r - dp(1f), strokePaint)

        // Marcas cardinais sutis na borda da base
        strokePaint.strokeWidth = dp(1.2f)
        strokePaint.color = withAlpha(p.ornament, (alpha * 0.45f).toInt())
        val baseAngles = if (p.diagonalNotches) intArrayOf(45, 135, 225, 315) else intArrayOf(0, 90, 180, 270)
        for (deg in baseAngles) {
            val rad = Math.toRadians(deg.toDouble())
            canvas.drawLine(
                cx + cos(rad).toFloat() * (r - dp(8f)),
                cy + sin(rad).toFloat() * (r - dp(8f)),
                cx + cos(rad).toFloat() * (r - dp(2f)),
                cy + sin(rad).toFloat() * (r - dp(2f)),
                strokePaint,
            )
        }
    }

    private fun drawStickKnob(
        canvas: Canvas,
        el: ControlElement,
        cx: Float,
        cy: Float,
        r: Float,
        alpha: Int,
        pressed: Boolean,
    ) {
        val p = palette
        val (nx, ny) = stickPos[el.id] ?: (0f to 0f)
        lastDrawnStickPos[el.id] = nx to ny
        val knobR = r * 0.40f
        val maxTravel = r - knobR * 0.68f
        val kx = cx + nx * maxTravel
        val ky = cy + ny * maxTravel

        drawDarkMedallion(canvas, kx, ky, knobR, alpha, pressed, ornate = false)

        // Anel central gravado no knob
        strokePaint.strokeWidth = dp(1.1f)
        strokePaint.color = withAlpha(if (pressed) p.pressedIcon else p.ornament, (alpha * 0.65f).toInt())
        canvas.drawCircle(kx, ky, knobR * 0.46f, strokePaint)
    }

    private fun drawDpad(
        canvas: Canvas,
        el: ControlElement,
        cx: Float,
        cy: Float,
        r: Float,
        alpha: Int,
        pressed: Boolean,
        activeInputsOverride: Set<PadInput>? = null,
    ) {
        val p = palette
        val minimalMenu = isMenuLayout()
        if (!minimalMenu) {
            // Base sombria da cruz de equipamentos (Magia / Item / Mao E / Mao D)
            fillPaint.shader = RadialGradient(
                cx,
                cy,
                r,
                withAlpha(p.fillInner, (alpha * 0.48f).toInt()),
                withAlpha(p.fillOuter, (alpha * 0.68f).toInt()),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, r, fillPaint)
            fillPaint.shader = null

            strokePaint.strokeWidth = dp(1.3f)
            strokePaint.color = withAlpha(if (pressed) p.pressedRim else p.rimOuter, (alpha * 0.72f).toInt())
            canvas.drawCircle(cx, cy, r - dp(1f), strokePaint)
        } else {
            // No modo MENU: base ultra-sutil sem aro pesado (estilo jogos Android nativos)
            fillPaint.shader = null
            fillPaint.color = withAlpha(p.fillOuter, (alpha * 0.24f).toInt())
            canvas.drawCircle(cx, cy, r * 0.94f, fillPaint)
        }

        val armW = r * 0.30f
        val armL = r * 0.84f
        val gap = r * 0.14f
        val activeInputs = activeInputsOverride
            ?: active.values.firstOrNull { it.element.id == el.id }?.dpadInputs
            ?: emptySet()

        fun drawArm(left: Float, top: Float, right: Float, bottom: Float, hi: Boolean, glyph: String) {
            fillPaint.color = withAlpha(
                if (hi) p.pressedInner else p.fillInner,
                (alpha * if (hi) 0.92f else 0.84f).toInt(),
            )
            rectF.set(left, top, right, bottom)
            canvas.drawRoundRect(rectF, dp(4f), dp(4f), fillPaint)

            strokePaint.strokeWidth = dp(1.1f)
            strokePaint.color = withAlpha(if (hi) p.pressedRim else p.rimOuter, (alpha * 0.85f).toInt())
            canvas.drawRoundRect(rectF, dp(4f), dp(4f), strokePaint)

            badgePaint.color = withAlpha(if (hi) p.pressedIcon else p.iconColor, (alpha * 0.82f).toInt())
            badgePaint.textSize = (r * 0.22f).coerceIn(dp(7f), dp(12f))
            val fm = badgePaint.fontMetrics
            val ty = (top + bottom) * 0.5f - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(glyph, (left + right) * 0.5f, ty, badgePaint)
        }

        // Setas goticas + simbolos dos 4 slots de equipamento de Dark Souls
        drawArm(cx - armW, cy - armL, cx + armW, cy - gap, PadInput.UP in activeInputs, "▲")
        drawArm(cx - armW, cy + gap, cx + armW, cy + armL, PadInput.DOWN in activeInputs, "▼")
        drawArm(cx - armL, cy - armW, cx - gap, cy + armW, PadInput.LEFT in activeInputs, "◀")
        drawArm(cx + gap, cy - armW, cx + armL, cy + armW, PadInput.RIGHT in activeInputs, "▶")

        // Nucleo central metalico
        fillPaint.color = withAlpha(p.rimOuter, (alpha * 0.55f).toInt())
        canvas.drawCircle(cx, cy, r * 0.10f, fillPaint)
    }

    private fun labelFor(el: ControlElement): String {
        val first = el.inputs.firstOrNull() ?: return el.label
        return symbolFor(first, style)
    }

    private fun badgeFor(el: ControlElement): String? {
        if (badge == ButtonBadge.NONE) return null
        val first = el.inputs.firstOrNull() ?: return null
        if (game == SoulsGame.DS3) return SoulsControls.ps4Label(first)
        val s = when (badge) {
            ButtonBadge.XBOX -> ControlStyle.XBOX
            ButtonBadge.PLAYSTATION -> ControlStyle.PLAYSTATION
            ButtonBadge.NINTENDO -> ControlStyle.NINTENDO
            ButtonBadge.NONE -> return null
        }
        return symbolFor(first, s)
    }

    // DS3 (PS4): sempre os rotulos do DualShock 4, qualquer que seja o estilo escolhido para o DS1/DS2.
    private fun symbolFor(input: PadInput, s: ControlStyle): String = if (game == SoulsGame.DS3) SoulsControls.ps4Label(input) else when (s) {
        ControlStyle.PLAYSTATION -> when (input) {
            PadInput.A -> "✕"
            PadInput.B -> "○"
            PadInput.X -> "□"
            PadInput.Y -> "△"
            PadInput.LB -> "L1"
            PadInput.RB -> "R1"
            PadInput.LT -> "L2"
            PadInput.RT -> "R2"
            PadInput.BACK -> "SEL"
            PadInput.START -> "OPT"
            else -> input.name
        }
        ControlStyle.NINTENDO -> when (input) {
            PadInput.A -> "B"
            PadInput.B -> "A"
            PadInput.X -> "Y"
            PadInput.Y -> "X"
            PadInput.LB -> "L"
            PadInput.RB -> "R"
            PadInput.LT -> "ZL"
            PadInput.RT -> "ZR"
            PadInput.BACK -> "−"
            PadInput.START -> "+"
            else -> input.name
        }
        else -> when (input) {
            PadInput.BACK -> "BK"
            PadInput.START -> "ST"
            else -> input.name
        }
    }

    private fun hitTest(x: Float, y: Float): ControlElement? {
        var lookFallback: ControlElement? = null
        var bestDist = Float.MAX_VALUE
        var bestEl: ControlElement? = null

        for (el in layout.elements) {
            if (!isElementActiveVisible(el)) continue
            val (cx, cy) = centerOf(el)
            val r = radiusOf(el)
            if (el.kind == ElementKind.LOOK) {
                if (abs(x - cx) <= r && abs(y - cy) <= r) {
                    lookFallback = el
                }
                continue
            }
            if (isMenuPill(el)) {
                val (hw, hh) = menuPillHalfSize(el, r)
                val padX = dp(8f)
                val padY = dp(8f)
                if (abs(x - cx) <= hw + padX && abs(y - cy) <= hh + padY) {
                    val dist = hypot(x - cx, y - cy)
                    if (dist < bestDist) {
                        bestDist = dist
                        bestEl = el
                    }
                }
                continue
            }
            val hitR = r * 1.18f
            val dist = hypot(x - cx, y - cy)
            if (dist <= hitR && dist < bestDist) {
                bestDist = dist
                bestEl = el
            }
        }
        if (bestEl != null) return bestEl
        if (lookFallback != null) return lookFallback
        // Em modo Arrasto Direto (camera no dedo), qualquer area vazia na metade direita gira a camera
        // (inclusive no layout FULL onde o rstick foi ocultado).
        if (cameraDeltaMode && layout.kind != LayoutKind.MENU && x >= width * 0.42f) {
            return layout.elements.firstOrNull { it.kind == ElementKind.LOOK }
                ?: ControlElement("look_auto", ElementKind.LOOK, emptySet(), "", 0.70f, 0.50f, 260f)
        }
        return null
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = event.getX(idx)
                val y = event.getY(idx)
                val el = hitTest(x, y) ?: return false
                val ptr = ActivePointer(el, x, y, x, y, x, y, SystemClock.uptimeMillis())
                active[pid] = ptr
                if (hapticsEnabled && el.kind != ElementKind.LOOK) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                when (el.kind) {
                    ElementKind.BUTTON -> listener?.onPress(el)
                    ElementKind.STICK -> updateStick(ptr)
                    ElementKind.DPAD -> updateDpad(ptr)
                    ElementKind.LOOK -> Unit
                }
                if (el.kind != ElementKind.LOOK) {
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                var handled = false
                var needsRedraw = false
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    val ptr = active[id] ?: continue
                    handled = true
                    ptr.lastX = ptr.curX
                    ptr.lastY = ptr.curY
                    ptr.curX = event.getX(i)
                    ptr.curY = event.getY(i)
                    if (!ptr.moved && hypot(ptr.curX - ptr.startX, ptr.curY - ptr.startY) > dp(10f)) {
                        ptr.moved = true
                    }
                    when (ptr.element.kind) {
                        ElementKind.STICK -> {
                            updateStick(ptr)
                            val cur = stickPos[ptr.element.id]
                            val prev = lastDrawnStickPos[ptr.element.id]
                            if (cur != null && (prev == null || abs(cur.first - prev.first) >= 0.04f || abs(cur.second - prev.second) >= 0.04f)) {
                                needsRedraw = true
                            }
                        }
                        ElementKind.DPAD -> {
                            val before = ptr.dpadInputs
                            updateDpad(ptr)
                            if (ptr.dpadInputs != before) needsRedraw = true
                        }
                        ElementKind.LOOK -> updateLook(ptr)
                        ElementKind.BUTTON -> Unit
                    }
                }
                if (needsRedraw) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastStickInvalidateMs >= 33L) {
                        lastStickInvalidateMs = now
                        invalidate()
                    }
                }
                return handled
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val ptr = active.remove(pid) ?: return false
                when (ptr.element.kind) {
                    ElementKind.BUTTON -> listener?.onRelease(ptr.element)
                    ElementKind.STICK -> {
                        stickPos.remove(ptr.element.id)
                        lastDrawnStickPos.remove(ptr.element.id)
                        listener?.onStick(ptr.element.id == "rstick", 0f, 0f)
                    }
                    ElementKind.DPAD -> {
                        if (ptr.dpadInputs.isNotEmpty()) {
                            listener?.onDpad(ptr.element, emptySet())
                        }
                    }
                    ElementKind.LOOK -> {
                        removeCallbacks(lookIdleStop)
                        listener?.onStick(true, 0f, 0f)
                        val elapsed = SystemClock.uptimeMillis() - ptr.downTime
                        if (action != MotionEvent.ACTION_CANCEL && !ptr.moved && elapsed < 220L) {
                            listener?.onLookTap(ptr.element)
                        }
                    }
                }
                if (ptr.element.kind != ElementKind.LOOK) {
                    invalidate()
                }
                return true
            }
        }
        return false
    }

    private fun updateStick(ptr: ActivePointer) {
        val (cx, cy) = centerOf(ptr.element)
        val maxR = radiusOf(ptr.element) * 0.78f
        val dx = ptr.curX - cx
        val dy = ptr.curY - cy
        val dist = hypot(dx, dy)
        val norm = if (dist > maxR && dist > 0f) maxR / dist else 1f
        val nx = ((dx * norm) / maxR).coerceIn(-1f, 1f)
        val ny = ((dy * norm) / maxR).coerceIn(-1f, 1f)
        val deadzone = 0.08f
        val outX = if (abs(nx) < deadzone) 0f else nx
        val outY = if (abs(ny) < deadzone) 0f else ny
        stickPos[ptr.element.id] = outX to outY
        listener?.onStick(ptr.element.id == "rstick", outX, outY)
    }

    private fun updateLook(ptr: ActivePointer) {
        val sens = cameraSensitivity.coerceIn(0.3f, 2.5f)
        if (cameraDeltaMode) {
            val now = SystemClock.uptimeMillis()
            val dtSec = ((now - ptr.lastMoveTime).coerceIn(8L, 80L)) / 1000f
            ptr.lastMoveTime = now
            val rawDx = ptr.curX - ptr.lastX
            val rawDy = ptr.curY - ptr.lastY
            // Velocidade em px/s normalizada por 200 dp/s (limpa a deadzone de ~0.20 do Dark Souls em 60/120 Hz)
            val fullSpeedPx = dp(200f) / sens
            val instX = (rawDx / dtSec) / fullSpeedPx
            val instY = (rawDy / dtSec) / fullSpeedPx
            ptr.lookVelX = ptr.lookVelX * 0.35f + instX * 0.65f
            ptr.lookVelY = ptr.lookVelY * 0.35f + instY * 0.65f
            val mag = hypot(ptr.lookVelX, ptr.lookVelY)
            if (mag < 0.03f) {
                listener?.onStick(true, 0f, 0f)
            } else {
                // Curva com piso 0.28 para superar a zona morta nativa do analogico direito do DS1
                val boosted = (0.28f + mag.coerceAtMost(1f) * 0.72f).coerceAtMost(1f)
                val k = boosted / mag
                listener?.onStick(true, (ptr.lookVelX * k).coerceIn(-1f, 1f), (ptr.lookVelY * k).coerceIn(-1f, 1f))
            }
            removeCallbacks(lookIdleStop)
            postDelayed(lookIdleStop, 60L)
        } else {
            val scale = dp(56f) / sens
            val nx = ((ptr.curX - ptr.startX) / scale).coerceIn(-1f, 1f)
            val ny = ((ptr.curY - ptr.startY) / scale).coerceIn(-1f, 1f)
            listener?.onStick(true, nx, ny)
        }
    }

    private fun updateDpad(ptr: ActivePointer) {
        val (cx, cy) = centerOf(ptr.element)
        val dx = ptr.curX - cx
        val dy = ptr.curY - cy
        val r = radiusOf(ptr.element)
        val next = mutableSetOf<PadInput>()
        if (hypot(dx, dy) > r * 0.22f) {
            val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
            val rad = Math.toRadians(angle)
            val vx = cos(rad)
            val vy = sin(rad)
            if (vx > 0.38) next += PadInput.RIGHT
            if (vx < -0.38) next += PadInput.LEFT
            if (vy > 0.38) next += PadInput.DOWN
            if (vy < -0.38) next += PadInput.UP
        }
        if (next != ptr.dpadInputs) {
            ptr.dpadInputs = next
            listener?.onDpad(ptr.element, next)
        }
    }
}
