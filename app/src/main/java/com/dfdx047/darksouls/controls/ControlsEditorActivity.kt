package com.dfdx047.darksouls.controls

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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.dfdx047.darksouls.R
import com.dfdx047.darksouls.data.LauncherPrefs
import com.dfdx047.darksouls.data.SoulsGame
import com.dfdx047.darksouls.game.TouchControlsView
import com.dfdx047.darksouls.ui.theme.BonfireColors
import com.dfdx047.darksouls.ui.theme.DarkSoulsTheme
import kotlin.math.roundToInt

class ControlsEditorActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = LauncherPrefs(this)
        setContent {
            DarkSoulsTheme(prefs.themeMode, prefs.darkMode) {
                ControlsEditorContent(prefs = prefs, onClose = { finish() })
            }
        }
    }
}

@Composable
private fun ControlsEditorContent(prefs: LauncherPrefs, onClose: () -> Unit) {
    var kind by remember { mutableStateOf(LayoutKind.GAMEPLAY) }
    var previewGame by remember { mutableStateOf(prefs.selectedGame) }
    var elements by remember(kind) { mutableStateOf(ControlLayoutStore.load(kind).elements) }
    var selectedId by remember(kind) { mutableStateOf<String?>(null) }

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
            val isSel = el.id == selectedId
            val shape = if (el.kind == ElementKind.LOOK) RoundedCornerShape(16.dp) else CircleShape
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
                            (el.x * maxW - pxSize / 2f).roundToInt(),
                            (el.y * maxH - pxSize / 2f).roundToInt(),
                        )
                    }
                    .size(el.sizeDp.dp)
                    .background(bg, shape)
                    .border(if (isSel) 2.dp else 1.dp, border, shape)
                    .pointerInput(el.id, maxW, maxH) {
                        detectTapGestures { selectedId = el.id }
                    }
                    .pointerInput(el.id, maxW, maxH) {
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
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(BonfireColors.StoneDark.copy(alpha = 0.90f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.editor_title), color = BonfireColors.Parchment, fontSize = 13.sp, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = {
                previewGame = if (previewGame == SoulsGame.DS1) SoulsGame.DS2 else SoulsGame.DS1
            }) {
                Text(
                    if (previewGame == SoulsGame.DS1) "DS1" else "DS2",
                    color = if (previewGame == SoulsGame.DS1) BonfireColors.Ember else Color(0xFFB8C4E0),
                    fontSize = 11.sp,
                )
            }
            LayoutKind.entries.forEach { k ->
                OutlinedButton(onClick = { kind = k }) {
                    Text(k.name, color = if (k == kind) BonfireColors.Ember else BonfireColors.Ash, fontSize = 11.sp)
                }
            }
            OutlinedButton(onClick = {
                elements = SoulsControls.defaultLayout(kind).elements
                selectedId = null
            }) { Text(stringResource(R.string.reset), fontSize = 11.sp) }
            Button(onClick = {
                ControlLayoutStore.save(ControlLayout(elements, kind))
                onClose()
            }) { Text(stringResource(R.string.editor_save), fontSize = 11.sp) }
        }

        // Barra inferior de ajuste do botao selecionado
        if (selected != null) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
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
            }
        } else {
            Text(
                stringResource(R.string.editor_hint),
                color = BonfireColors.Ash,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp),
            )
        }
    }
}
