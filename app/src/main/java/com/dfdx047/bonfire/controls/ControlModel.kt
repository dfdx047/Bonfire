// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.controls

import com.dfdx047.bonfire.data.AppPaths
import com.dfdx047.bonfire.data.SoulsGame
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class PadInput {
    A, B, X, Y, LB, RB, LT, RT, BACK, START, L3, R3, UP, DOWN, LEFT, RIGHT
}

enum class ElementKind { BUTTON, STICK, DPAD, LOOK }

enum class LayoutKind { GAMEPLAY, MENU, FULL }

enum class ActionIcon {
    NONE,
    LIGHT_ATTACK,  // RB: espada ataque leve
    HEAVY_ATTACK,  // RT: golpe pesado / cutelo
    SHIELD_GUARD,  // LB: escudo defesa
    PARRY,         // LT: aparar / contra-ataque
    ESTUS,         // X: frasco de Estus / item
    TWO_HAND,      // Y: empunhadura 2 maos
    ROLL_DODGE,    // B: rolar / esquiva / correr
    INTERACT,      // A: acao / fogueira / confirmar
    LOCK_ON,       // R3: travar alvo
    JUMP_L3,       // L3: salto (DS2) / clique esquerdo
    GESTURE_BACK,  // BACK: gestos
    MENU_START,    // START: menu do jogo
    // Icones semanticos minimalistas para o layout de menus
    MENU_CONFIRM,  // A: confirmar / selecionar (check)
    MENU_BACK,     // B: voltar / cancelar (seta retorno)
    MENU_OPTION,   // X: opcoes / remover / detalhes
    MENU_SWITCH,   // Y: alternar tela / ordenar
    MENU_TAB_PREV, // LB: aba anterior
    MENU_TAB_NEXT, // RB: proxima aba
    MENU_PAGE_PREV,// LT: pagina / rotacao esquerda
    MENU_PAGE_NEXT,// RT: pagina / rotacao direita
    MENU_HELP,     // BACK: ajuda / explicacao
    TOUCHPAD,      // DS3: touchpad do DualShock 4 (menu de gestos)
}

data class ControlElement(
    val id: String,
    val kind: ElementKind,
    val inputs: Set<PadInput>,
    val label: String,
    val x: Float,
    val y: Float,
    val sizeDp: Float,
    val opacity: Float = 1f,
    val visible: Boolean = true,
    val icon: ActionIcon = ActionIcon.NONE,
)

data class ControlLayout(
    val elements: List<ControlElement>,
    val kind: LayoutKind = LayoutKind.GAMEPLAY,
    val version: Int = LAYOUT_VERSION,
) {
    companion object {
        const val LAYOUT_VERSION = 3
    }
}

/**
 * Mapeamento completo adaptado para Dark Souls 1 e Dark Souls II no Xbox 360:
 * - Analogico E: mover | Analogico D / Zona LOOK: camera | R3: travar alvo (Lock-on)
 * - RB: ataque leve | RT: ataque forte | LB: defesa (escudo) | LT: aparar (parry)
 * - B: rolar/correr | A: acao/interagir | X: Estus/item | Y: 2 maos | L3: salto (DS2)
 * - D-Pad: Cima magia, Baixo item, Esquerda arma E, Direita arma D
 * - Start: menu | Back: gestos
 * Posicionamento ergonomico nas bordas laterais para manter todo o centro da tela livre.
 */
object SoulsControls {
    fun defaultGameplay(): ControlLayout {
        val cx = 0.885f
        val cy = 0.72f
        return ControlLayout(
            elements = listOf(
                ControlElement("look", ElementKind.LOOK, setOf(PadInput.R3), "CÂM", 0.64f, 0.44f, 260f),
                ControlElement("stick", ElementKind.STICK, emptySet(), "MOVER", 0.135f, 0.74f, 146f),
                ControlElement("dpad", ElementKind.DPAD, emptySet(), "EQUIP", 0.082f, 0.24f, 102f),
                // Defesa & Parry na borda esquerda superior do arco do polegar
                ControlElement("lb_guard", ElementKind.BUTTON, setOf(PadInput.LB), "LB", 0.175f, 0.45f, 54f, icon = ActionIcon.SHIELD_GUARD),
                ControlElement("lt_parry", ElementKind.BUTTON, setOf(PadInput.LT), "LT", 0.068f, 0.47f, 50f, icon = ActionIcon.PARRY),
                ControlElement("l3_jump", ElementKind.BUTTON, setOf(PadInput.L3), "L3", 0.255f, 0.85f, 44f, icon = ActionIcon.JUMP_L3),
                // Losango principal de acoes no polegar direito
                ControlElement("x_item", ElementKind.BUTTON, setOf(PadInput.X), "X", cx - 0.072f, cy, 56f, icon = ActionIcon.ESTUS),
                ControlElement("y_twohand", ElementKind.BUTTON, setOf(PadInput.Y), "Y", cx, cy - 0.17f, 54f, icon = ActionIcon.TWO_HAND),
                ControlElement("b_roll", ElementKind.BUTTON, setOf(PadInput.B), "B", cx + 0.072f, cy, 60f, icon = ActionIcon.ROLL_DODGE),
                ControlElement("a_action", ElementKind.BUTTON, setOf(PadInput.A), "A", cx, cy + 0.17f, 56f, icon = ActionIcon.INTERACT),
                // Ataques (RB / RT) e Lock-On (R3) no arco superior direito
                ControlElement("rb_light", ElementKind.BUTTON, setOf(PadInput.RB), "RB", 0.765f, 0.56f, 58f, icon = ActionIcon.LIGHT_ATTACK),
                ControlElement("rt_heavy", ElementKind.BUTTON, setOf(PadInput.RT), "RT", 0.82f, 0.36f, 52f, icon = ActionIcon.HEAVY_ATTACK),
                ControlElement("r3_lock", ElementKind.BUTTON, setOf(PadInput.R3), "R3", 0.925f, 0.30f, 48f, icon = ActionIcon.LOCK_ON),
                // Sistema (Back / Start) discretos no topo
                ControlElement("back", ElementKind.BUTTON, setOf(PadInput.BACK), "BACK", 0.39f, 0.085f, 40f, icon = ActionIcon.GESTURE_BACK),
                ControlElement("start", ElementKind.BUTTON, setOf(PadInput.START), "START", 0.61f, 0.085f, 40f, icon = ActionIcon.MENU_START),
            ),
            kind = LayoutKind.GAMEPLAY,
        )
    }

    /**
     * Layout de menus ultra-minimalista e compacto (estilo jogos nativos de Android):
     * - Canto inferior esquerdo: D-Pad compacto sem borda pesada.
     * - Canto inferior direito: cluster compacto A (Confirmar ✓), B (Voltar ↩), X (Opcoes ◈), Y (Alternar ⇄).
     * - Faixa superior lateral: pilulas finas de abas/paginas (LT, LB | RB, RT) + BACK (?) e START (☰).
     * Deixa >90% da tela livre para inventario, equipamentos, fogueira, lojas e criacao de personagem.
     */
    fun defaultMenu(): ControlLayout = ControlLayout(
        elements = listOf(
            ControlElement("m_dpad", ElementKind.DPAD, emptySet(), "DPAD", 0.095f, 0.79f, 116f, opacity = 0.88f),
            // Pilulas compactas de navegacao de abas e paginas nas bordas laterais (livres dos menus do DS1 e DS2)
            ControlElement("m_lt", ElementKind.BUTTON, setOf(PadInput.LT), "LT", 0.062f, 0.33f, 34f, opacity = 0.80f, icon = ActionIcon.MENU_PAGE_PREV),
            ControlElement("m_lb", ElementKind.BUTTON, setOf(PadInput.LB), "LB", 0.062f, 0.44f, 34f, opacity = 0.86f, icon = ActionIcon.MENU_TAB_PREV),
            ControlElement("m_rb", ElementKind.BUTTON, setOf(PadInput.RB), "RB", 0.938f, 0.33f, 34f, opacity = 0.86f, icon = ActionIcon.MENU_TAB_NEXT),
            ControlElement("m_rt", ElementKind.BUTTON, setOf(PadInput.RT), "RT", 0.938f, 0.44f, 34f, opacity = 0.80f, icon = ActionIcon.MENU_PAGE_NEXT),
            // Ajuda (BACK) e Fechar/Pular (START) discretos no topo central
            ControlElement("m_back", ElementKind.BUTTON, setOf(PadInput.BACK), "BACK", 0.455f, 0.068f, 32f, opacity = 0.78f, icon = ActionIcon.MENU_HELP),
            ControlElement("m_start", ElementKind.BUTTON, setOf(PadInput.START), "START", 0.545f, 0.068f, 32f, opacity = 0.82f, icon = ActionIcon.MENU_START),
            // Cluster compacto de acoes de menu no canto inferior direito (estilo RPG mobile nativo)
            ControlElement("m_a", ElementKind.BUTTON, setOf(PadInput.A), "A", 0.922f, 0.835f, 54f, opacity = 0.95f, icon = ActionIcon.MENU_CONFIRM),
            ControlElement("m_b", ElementKind.BUTTON, setOf(PadInput.B), "B", 0.840f, 0.848f, 46f, opacity = 0.90f, icon = ActionIcon.MENU_BACK),
            ControlElement("m_x", ElementKind.BUTTON, setOf(PadInput.X), "X", 0.846f, 0.692f, 40f, opacity = 0.85f, icon = ActionIcon.MENU_OPTION),
            ControlElement("m_y", ElementKind.BUTTON, setOf(PadInput.Y), "Y", 0.924f, 0.672f, 40f, opacity = 0.85f, icon = ActionIcon.MENU_SWITCH),
        ),
        kind = LayoutKind.MENU,
    )

    fun defaultFull(): ControlLayout = ControlLayout(
        elements = listOf(
            ControlElement("stick", ElementKind.STICK, emptySet(), "L", 0.135f, 0.72f, 140f),
            ControlElement("rstick", ElementKind.STICK, emptySet(), "R", 0.64f, 0.76f, 118f),
            ControlElement("dpad", ElementKind.DPAD, emptySet(), "DPAD", 0.33f, 0.78f, 108f),
            ControlElement("u_x", ElementKind.BUTTON, setOf(PadInput.X), "X", 0.80f, 0.68f, 54f, icon = ActionIcon.ESTUS),
            ControlElement("u_y", ElementKind.BUTTON, setOf(PadInput.Y), "Y", 0.875f, 0.50f, 54f, icon = ActionIcon.TWO_HAND),
            ControlElement("u_b", ElementKind.BUTTON, setOf(PadInput.B), "B", 0.945f, 0.68f, 54f, icon = ActionIcon.ROLL_DODGE),
            ControlElement("u_a", ElementKind.BUTTON, setOf(PadInput.A), "A", 0.875f, 0.85f, 54f, icon = ActionIcon.INTERACT),
            ControlElement("u_lb", ElementKind.BUTTON, setOf(PadInput.LB), "LB", 0.07f, 0.38f, 50f, icon = ActionIcon.SHIELD_GUARD),
            ControlElement("u_lt", ElementKind.BUTTON, setOf(PadInput.LT), "LT", 0.07f, 0.19f, 50f, icon = ActionIcon.PARRY),
            ControlElement("u_rb", ElementKind.BUTTON, setOf(PadInput.RB), "RB", 0.93f, 0.36f, 50f, icon = ActionIcon.LIGHT_ATTACK),
            ControlElement("u_rt", ElementKind.BUTTON, setOf(PadInput.RT), "RT", 0.93f, 0.18f, 50f, icon = ActionIcon.HEAVY_ATTACK),
            ControlElement("u_l3", ElementKind.BUTTON, setOf(PadInput.L3), "L3", 0.25f, 0.48f, 42f, icon = ActionIcon.JUMP_L3),
            ControlElement("u_r3", ElementKind.BUTTON, setOf(PadInput.R3), "R3", 0.75f, 0.44f, 44f, icon = ActionIcon.LOCK_ON),
            ControlElement("u_back", ElementKind.BUTTON, setOf(PadInput.BACK), "BACK", 0.39f, 0.085f, 40f, icon = ActionIcon.GESTURE_BACK),
            ControlElement("u_start", ElementKind.BUTTON, setOf(PadInput.START), "START", 0.61f, 0.085f, 40f, icon = ActionIcon.MENU_START),
        ),
        kind = LayoutKind.FULL,
    )

    fun defaultLayout(kind: LayoutKind): ControlLayout = when (kind) {
        LayoutKind.GAMEPLAY -> defaultGameplay()
        LayoutKind.MENU -> defaultMenu()
        LayoutKind.FULL -> defaultFull()
    }

    /** O layout padrao do jogo: DS1/DS2 (Xbox 360) usam os de sempre; o DS3 (PS4) tem os seus, com rotulos do
     *  DualShock 4 e o touchpad (BACK do pad virtual = touchpad no Ds3Pad, que abre os gestos). */
    fun defaultLayout(kind: LayoutKind, game: SoulsGame?): ControlLayout =
        if (game == SoulsGame.DS3) ds3Layout(kind) else defaultLayout(kind)

    /** Rotulo do DualShock 4 para uma entrada do pad virtual (A=cruz, B=circulo, X=quadrado, Y=triangulo). */
    fun ps4Label(input: PadInput): String = when (input) {
        PadInput.A -> "✕"
        PadInput.B -> "○"
        PadInput.X -> "□"
        PadInput.Y -> "△"
        PadInput.LB -> "L1"
        PadInput.RB -> "R1"
        PadInput.LT -> "L2"
        PadInput.RT -> "R2"
        PadInput.BACK -> "TOUCHPAD"
        PadInput.START -> "OPTIONS"
        else -> input.name
    }

    /** Os layouts do DS3: as mesmas posicoes dos do DS1/DS2, rotulos de PS4, o touchpad no centro do topo
     *  (onde fica no DualShock 4) e o OPTIONS a direita dele. */
    private fun ds3Layout(kind: LayoutKind): ControlLayout {
        val base = defaultLayout(kind)
        val els = base.elements.map { el ->
            val first = el.inputs.firstOrNull()
            when {
                el.kind != ElementKind.BUTTON || first == null -> el
                first == PadInput.BACK -> el.copy(
                    id = if (kind == LayoutKind.MENU) "m_touchpad" else if (kind == LayoutKind.FULL) "u_touchpad" else "touchpad",
                    label = ps4Label(first), icon = ActionIcon.TOUCHPAD,
                    x = if (kind == LayoutKind.MENU) 0.43f else 0.44f,
                    sizeDp = if (kind == LayoutKind.MENU) el.sizeDp else 36f,
                )
                first == PadInput.START -> el.copy(
                    label = ps4Label(first),
                    x = if (kind == LayoutKind.MENU) 0.57f else 0.60f,
                    sizeDp = if (kind == LayoutKind.MENU) el.sizeDp else 36f,
                )
                else -> el.copy(label = ps4Label(first))
            }
        }
        return ControlLayout(els, kind)
    }

    fun inferIcon(inputs: Set<PadInput>): ActionIcon = when (inputs.firstOrNull()) {
        PadInput.RB -> ActionIcon.LIGHT_ATTACK
        PadInput.RT -> ActionIcon.HEAVY_ATTACK
        PadInput.LB -> ActionIcon.SHIELD_GUARD
        PadInput.LT -> ActionIcon.PARRY
        PadInput.X -> ActionIcon.ESTUS
        PadInput.Y -> ActionIcon.TWO_HAND
        PadInput.B -> ActionIcon.ROLL_DODGE
        PadInput.A -> ActionIcon.INTERACT
        PadInput.R3 -> ActionIcon.LOCK_ON
        PadInput.L3 -> ActionIcon.JUMP_L3
        PadInput.BACK -> ActionIcon.GESTURE_BACK
        PadInput.START -> ActionIcon.MENU_START
        else -> ActionIcon.NONE
    }
}

/** Os layouts salvos: DS1 e DS2 dividem os mesmos arquivos (como sempre); o DS3 tem os seus (layout_ds3_*). */
enum class LayoutGroup { SOULS_360, DS3;
    companion object {
        fun of(game: SoulsGame?): LayoutGroup = if (game == SoulsGame.DS3) DS3 else SOULS_360
    }
}

object ControlLayoutStore {
    private fun fileFor(kind: LayoutKind, game: SoulsGame? = null): File = when (LayoutGroup.of(game)) {
        LayoutGroup.DS3 -> File(AppPaths.controlsDir, "layout_ds3_${kind.name.lowercase()}_v1.json")
        LayoutGroup.SOULS_360 -> when (kind) {
            LayoutKind.GAMEPLAY -> AppPaths.controlsFile
            LayoutKind.MENU -> AppPaths.controlsMenuFile
            LayoutKind.FULL -> AppPaths.controlsFullFile
        }
    }

    fun load(kind: LayoutKind = LayoutKind.GAMEPLAY, game: SoulsGame? = null): ControlLayout {
        val f = fileFor(kind, game)
        if (!f.isFile) return SoulsControls.defaultLayout(kind, game)
        return runCatching {
            val root = JSONObject(f.readText())
            val version = root.optInt("version", 1)
            if (version < ControlLayout.LAYOUT_VERSION) {
                return SoulsControls.defaultLayout(kind, game)
            }
            val arr = root.getJSONArray("elements")
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val inputs = buildSet {
                        val ins = o.optJSONArray("inputs")
                        if (ins != null) {
                            for (j in 0 until ins.length()) {
                                runCatching { add(PadInput.valueOf(ins.getString(j))) }
                            }
                        }
                    }
                    val iconName = o.optString("icon", "")
                    val icon = runCatching { ActionIcon.valueOf(iconName) }
                        .getOrElse { SoulsControls.inferIcon(inputs) }
                    add(
                        ControlElement(
                            id = o.getString("id"),
                            kind = ElementKind.valueOf(o.getString("kind")),
                            inputs = inputs,
                            label = o.optString("label", ""),
                            x = o.getDouble("x").toFloat().coerceIn(0.03f, 0.97f),
                            y = o.getDouble("y").toFloat().coerceIn(0.05f, 0.95f),
                            sizeDp = o.getDouble("sizeDp").toFloat().coerceIn(28f, 340f),
                            opacity = o.optDouble("opacity", 1.0).toFloat().coerceIn(0.1f, 1f),
                            visible = o.optBoolean("visible", true),
                            icon = icon,
                        )
                    )
                }
            }
            ControlLayout(list, kind, version)
        }.getOrElse { SoulsControls.defaultLayout(kind, game) }
    }

    fun save(layout: ControlLayout, game: SoulsGame? = null) {
        val f = fileFor(layout.kind, game)
        f.parentFile?.mkdirs()
        val arr = JSONArray()
        for (el in layout.elements) {
            val ins = JSONArray()
            el.inputs.forEach { ins.put(it.name) }
            arr.put(
                JSONObject()
                    .put("id", el.id)
                    .put("kind", el.kind.name)
                    .put("inputs", ins)
                    .put("label", el.label)
                    .put("x", el.x.toDouble())
                    .put("y", el.y.toDouble())
                    .put("sizeDp", el.sizeDp.toDouble())
                    .put("opacity", el.opacity.toDouble())
                    .put("visible", el.visible)
                    .put("icon", el.icon.name)
            )
        }
        val root = JSONObject()
            .put("version", ControlLayout.LAYOUT_VERSION)
            .put("kind", layout.kind.name)
            .put("elements", arr)
        f.writeText(root.toString(2))
    }

    fun reset(kind: LayoutKind, game: SoulsGame? = null) {
        fileFor(kind, game).delete()
    }

    fun resetAll() {
        LayoutKind.entries.forEach { fileFor(it).delete(); fileFor(it, SoulsGame.DS3).delete() }
    }
}
