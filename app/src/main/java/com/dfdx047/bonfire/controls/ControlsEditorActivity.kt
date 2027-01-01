// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.controls

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.LauncherPrefs
import com.dfdx047.bonfire.data.SoulsGame
import com.dfdx047.bonfire.game.TouchControlsView
import com.dfdx047.bonfire.ui.theme.BonfireColors
import com.dfdx047.bonfire.ui.theme.DarkSoulsTheme
import kotlin.math.roundToInt

class ControlsEditorActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.dfdx047.bonfire.data.AppPaths.init(this)
        val prefs = LauncherPrefs(this)
        // Aberto de dentro do jogo: o jogo que chamou; da launcher: o jogo escolhido.
        val game = intent?.getStringExtra(EXTRA_GAME)?.let { SoulsGame.byId(it) } ?: prefs.selectedGame
        setContent {
            DarkSoulsTheme(prefs.themeMode, prefs.darkMode) {
                ControlsEditorContent(prefs = prefs, initialGame = game, onClose = { finish() })
            }
        }
    }

    companion object {
        const val EXTRA_GAME = "com.dfdx047.bonfire.EDITOR_GAME"
    }
}

/** Os jogos que o editor alterna: DS1 e DS2 dividem os layouts (Xbox 360); o DS3 (PS4) tem os seus. */
private fun editorGames(): List<SoulsGame> =
    if (com.dfdx047.bonfire.BuildConfig.HAS_DS3) listOf(SoulsGame.DS1, SoulsGame.DS2, SoulsGame.DS3) else listOf(SoulsGame.DS1, SoulsGame.DS2)

@Composable
private fun ControlsEditorContent(prefs: LauncherPrefs, initialGame: SoulsGame, onClose: () -> Unit) {
    var kind by remember { mutableStateOf(LayoutKind.GAMEPLAY) }
    var previewGame by remember { mutableStateOf(if (initialGame == SoulsGame.DS1_PC) SoulsGame.DS1 else initialGame) }
    val group = LayoutGroup.of(previewGame)
    // Cada layout aberto guarda as mudancas ate salvar: trocar de GAMEPLAY para outro (ou de jogo) as descartava.
    val edits = remember { mutableStateMapOf<Pair<LayoutKind, SoulsGame>, List<ControlElement>>() }
    val editKey = kind to if (group == LayoutGroup.DS3) SoulsGame.DS3 else SoulsGame.DS1
    val loaded = remember(editKey) { ControlLayoutStore.load(kind, previewGame).elements }
    var elements by remember(editKey) {
        object : androidx.compose.runtime.MutableState<List<ControlElement>> {
            override var value: List<ControlElement>
                get() = edits[editKey] ?: loaded
                set(v) { edits[editKey] = v }
            override fun component1() = value
            override fun component2(): (List<ControlElement>) -> Unit = { value = it }
        }
    }
    var selectedId by remember(kind, group) { mutableStateOf<String?>(null) }
    var addOpen by remember { mutableStateOf(false) }
    // A barra de ferramentas cobre o topo, onde ficam BACK/START (e o TOUCHPAD/OPTIONS do DS3): o botao ⇅ a leva para
    // baixo (e a de ajuste do botao para cima) para poder arrastar o que estiver embaixo dela.
    var barTop by remember { mutableStateOf(true) }

    val selected = elements.firstOrNull { it.id == selectedId }
    val density = LocalDensity.current
    val currentLayout = remember(elements, kind) { ControlLayout(elements, kind) }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(if (previewGame == SoulsGame.DS2) Color(0xFF0A0D12) else BonfireColors.Abyss),
    ) {
        val maxW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val maxH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        // Pre-visualizacao fiel dos botoes sombrios com icones de acao (DS1 Lordran / DS2 Drangleic)
        AndroidView(
            factory = { ctx ->
                TouchControlsView(ctx).apply {
                    isEnabled = false
                    style = prefs.controlStyle
                    badge = prefs.buttonBadge
                    globalOpacity = prefs.touchOpacity
                    globalScale = prefs.touchScale
                }
            },
            update = { view ->
                view.game = previewGame
                view.layout = currentLayout
                view.style = prefs.controlStyle
                view.badge = prefs.buttonBadge
                view.globalOpacity = prefs.touchOpacity
                view.globalScale = prefs.touchScale
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Alcas de arraste transparentes sobre cada elemento
        elements.forEach { el ->
            val pxSize = with(density) { el.sizeDp.dp.toPx() }
            // DS3: touchpad e OPTIONS sao pilulas largas (TouchControlsView): a alca tem a largura da pilula
            val pill = group == LayoutGroup.DS3 && el.kind == ElementKind.BUTTON &&
                (el.inputs.firstOrNull() == PadInput.BACK || el.inputs.firstOrNull() == PadInput.START)
            val wMul = if (pill) 2.6f else 1f
            val pxW = pxSize * wMul
            val isSel = el.id == selectedId
            val shape = if (el.kind == ElementKind.LOOK || pill) RoundedCornerShape(16.dp) else CircleShape
            val bg = when {
                !el.visible -> Color(0x28FFFFFF)
                el.kind == ElementKind.LOOK -> Color(0x16FFA24A)
                isSel -> Color(0x24FF9E44)
                else -> Color.Transparent
            }
            val border = when {
                isSel -> BonfireColors.Ember
                el.kind == ElementKind.LOOK -> BonfireColors.Cinder.copy(alpha = 0.45f)
                !el.visible -> BonfireColors.Ash.copy(alpha = 0.35f)
                else -> Color.Transparent
            }

            Box(
                Modifier
                    .offset {
                        IntOffset(
                            (el.x * maxW - pxW / 2f).roundToInt(),
                            (el.y * maxH - pxSize / 2f).roundToInt(),
                        )
                    }
                    .size(width = (el.sizeDp * wMul).dp, height = el.sizeDp.dp)
                    .background(bg, shape)
                    .border(if (isSel) 2.dp else 1.dp, border, shape)
                    .pointerInput(el.id, editKey, maxW, maxH) {
                        detectTapGestures { selectedId = el.id }
                    }
                    .pointerInput(el.id, editKey, maxW, maxH) {
                        detectDragGestures(
                            onDragStart = { selectedId = el.id },
                            onDrag = { change, drag ->
                                change.consume()
                                elements = elements.map { item ->
                                    if (item.id != el.id) item
                                    else item.copy(
                                        x = (item.x + drag.x / maxW).coerceIn(0.04f, 0.96f),
                                        y = (item.y + drag.y / maxH).coerceIn(0.06f, 0.94f),
                                    )
                                }
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (el.kind == ElementKind.LOOK || !el.visible) {
                    Text(
                        el.label.ifBlank { el.id },
                        color = BonfireColors.Ash.copy(alpha = 0.7f),
                        fontSize = 10.sp,
                    )
                }
            }
        }

        // Barra superior
        Row(
            Modifier
                .align(if (barTop) Alignment.TopCenter else Alignment.BottomCenter)
                .fillMaxWidth()
                .background(BonfireColors.StoneDark.copy(alpha = 0.90f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.editor_title), color = BonfireColors.Parchment, fontSize = 13.sp, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { barTop = !barTop }) { Text("⇅", fontSize = 13.sp) }
            OutlinedButton(onClick = {
                // DS1 -> DS2 -> DS3: ao trocar de grupo (Xbox 360 <-> DS3) o editor carrega os layouts do outro jogo
                val games = editorGames()
                previewGame = games[(games.indexOf(previewGame).coerceAtLeast(0) + 1) % games.size]
            }) {
                Text(
                    when (previewGame) { SoulsGame.DS2 -> "DS2"; SoulsGame.DS3 -> "DS3"; else -> "DS1" },
                    color = when (previewGame) { SoulsGame.DS2 -> Color(0xFFB8C4E0); SoulsGame.DS3 -> Color(0xFFE0C9A0); else -> BonfireColors.Ember },
                    fontSize = 11.sp,
                )
            }
            LayoutKind.entries.forEach { k ->
                OutlinedButton(onClick = { kind = k }) {
                    Text(k.name, color = if (k == kind) BonfireColors.Ember else BonfireColors.Ash, fontSize = 11.sp)
                }
            }
            Box {
                OutlinedButton(onClick = { addOpen = true }) { Text("+", fontSize = 13.sp) }
                DropdownMenu(expanded = addOpen, onDismissRequest = { addOpen = false }) {
                    // Um botao a mais para qualquer entrada (ex.: um segundo ataque ou o touchpad do DS3 em outro canto)
                    PadInput.entries.forEach { input ->
                        DropdownMenuItem(
                            text = { Text(if (group == LayoutGroup.DS3) SoulsControls.ps4Label(input) else input.name) },
                            onClick = {
                                addOpen = false
                                val id = "add_${input.name.lowercase()}_${System.currentTimeMillis() % 100000}"
                                val label = if (group == LayoutGroup.DS3) SoulsControls.ps4Label(input) else input.name
                                val icon = if (group == LayoutGroup.DS3 && input == PadInput.BACK) ActionIcon.TOUCHPAD else SoulsControls.inferIcon(setOf(input))
                                elements = elements + ControlElement(id, ElementKind.BUTTON, setOf(input), label, 0.5f, 0.5f, 52f, icon = icon)
                                selectedId = id
                            },
                        )
                    }
                }
            }
            OutlinedButton(onClick = {
                elements = SoulsControls.defaultLayout(kind, previewGame).elements
                selectedId = null
            }) { Text(stringResource(R.string.reset), fontSize = 11.sp) }
            Button(onClick = {
                edits.forEach { (key, list) -> ControlLayoutStore.save(ControlLayout(list, key.first), key.second) }
                onClose()
            }) { Text(stringResource(R.string.editor_save), fontSize = 11.sp) }
        }

        // Barra inferior de ajuste do botao selecionado
        if (selected != null) {
            Row(
                Modifier
                    .align(if (barTop) Alignment.BottomCenter else Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(BonfireColors.StoneDark.copy(alpha = 0.92f))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(selected.label.ifBlank { selected.id }, color = BonfireColors.Ember, fontSize = 14.sp)
                Text(stringResource(R.string.editor_size), color = BonfireColors.Ash, fontSize = 12.sp)
                Slider(
                    value = selected.sizeDp,
                    onValueChange = { v ->
                        elements = elements.map { if (it.id == selected.id) it.copy(sizeDp = v) else it }
                    },
                    valueRange = 32f..220f,
                    modifier = Modifier.weight(1f),
                )
                Text(stringResource(R.string.editor_visible), color = BonfireColors.Ash, fontSize = 12.sp)
                Switch(
                    checked = selected.visible,
                    onCheckedChange = { vis ->
                        elements = elements.map { if (it.id == selected.id) it.copy(visible = vis) else it }
                    },
                )
                if (selected.id.startsWith("add_")) {
                    OutlinedButton(onClick = {
                        elements = elements.filterNot { it.id == selected.id }
                        selectedId = null
                    }) { Text(stringResource(R.string.editor_remove), fontSize = 11.sp) }
                }
            }
        } else {
            Text(
                stringResource(R.string.editor_hint),
                color = BonfireColors.Ash,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(if (barTop) Alignment.BottomCenter else Alignment.TopCenter)
                    .padding(vertical = 10.dp),
            )
        }
    }
}
