// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.controls

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.dfdx047.bonfire.data.AppPaths
import org.json.JSONObject
import java.io.File

enum class PadTarget(val label: String, val isAxis: Boolean = false) {
    A("A (Ação)"),
    B("B (Rolar / Correr)"),
    X("X (Estus / Item)"),
    Y("Y (2 Mãos)"),
    LB("LB (Defesa)"),
    RB("RB (Ataque Leve)"),
    LT("LT (Aparar / Parry)", true),
    RT("RT (Ataque Forte)", true),
    BACK("Back (Gestos)"),
    START("Start (Menu)"),
    L3("L3 (Pular / Correr)"),
    R3("R3 (Travar Alvo)"),
    UP("D-Pad ↑ (Magia)"),
    DOWN("D-Pad ↓ (Item)"),
    LEFT("D-Pad ← (Mão Esq.)"),
    RIGHT("D-Pad → (Mão Dir.)"),
}

data class PadSource(val key: Int = 0, val axis: Int = -1, val sign: Int = 0) {
    fun encode(): String = if (axis >= 0) "a$axis:$sign" else "k$key"
    val label: String
        get() = if (axis >= 0) {
            MotionEvent.axisToString(axis).removePrefix("AXIS_") + when (sign) {
                1 -> "+"
                -1 -> "-"
                else -> ""
            }
        } else {
            KeyEvent.keyCodeToString(key).removePrefix("KEYCODE_")
        }

    companion object {
        fun decode(s: String): PadSource? = runCatching {
            if (s.startsWith("a")) {
                val (a, b) = s.drop(1).split(":")
                PadSource(axis = a.toInt(), sign = b.toInt())
            } else {
                PadSource(key = s.drop(1).toInt())
            }
        }.getOrNull()
    }
}

typealias PadMap = Map<PadTarget, PadSource>

object PadMapper {
    private fun deviceKey(d: InputDevice) =
        "%04x_%04x_%s".format(d.vendorId, d.productId, d.name.replace(Regex("[^A-Za-z0-9]"), "_").take(40))

    private fun file(d: InputDevice) = File(AppPaths.padsDir, deviceKey(d) + ".json")

    fun isPad(d: InputDevice): Boolean {
        if (d.isVirtual) return false
        val s = d.sources
        return (s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
    }

    fun pads(): List<InputDevice> =
        InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter(::isPad)

    fun load(d: InputDevice): PadMap? {
        val f = file(d)
        if (!f.isFile) return null
        return runCatching {
            val o = JSONObject(f.readText())
            PadTarget.entries.mapNotNull { t ->
                PadSource.decode(o.optString(t.name, ""))?.let { t to it }
            }.toMap()
        }.getOrNull()
    }

    fun save(d: InputDevice, map: PadMap) {
        val o = JSONObject()
        map.forEach { (t, s) -> o.put(t.name, s.encode()) }
        file(d).parentFile?.mkdirs()
        file(d).writeText(o.toString(2))
    }

    fun clear(d: InputDevice) {
        file(d).delete()
    }

    fun auto(d: InputDevice): PadMap {
        val map = LinkedHashMap<PadTarget, PadSource>()
        map[PadTarget.A] = PadSource(key = KeyEvent.KEYCODE_BUTTON_A)
        map[PadTarget.B] = PadSource(key = KeyEvent.KEYCODE_BUTTON_B)
        map[PadTarget.X] = PadSource(key = KeyEvent.KEYCODE_BUTTON_X)
        map[PadTarget.Y] = PadSource(key = KeyEvent.KEYCODE_BUTTON_Y)
        map[PadTarget.LB] = PadSource(key = KeyEvent.KEYCODE_BUTTON_L1)
        map[PadTarget.RB] = PadSource(key = KeyEvent.KEYCODE_BUTTON_R1)
        map[PadTarget.LT] = PadSource(axis = MotionEvent.AXIS_LTRIGGER, sign = 1)
        map[PadTarget.RT] = PadSource(axis = MotionEvent.AXIS_RTRIGGER, sign = 1)
        map[PadTarget.BACK] = PadSource(key = KeyEvent.KEYCODE_BUTTON_SELECT)
        map[PadTarget.START] = PadSource(key = KeyEvent.KEYCODE_BUTTON_START)
        map[PadTarget.L3] = PadSource(key = KeyEvent.KEYCODE_BUTTON_THUMBL)
        map[PadTarget.R3] = PadSource(key = KeyEvent.KEYCODE_BUTTON_THUMBR)
        map[PadTarget.UP] = PadSource(key = KeyEvent.KEYCODE_DPAD_UP)
        map[PadTarget.DOWN] = PadSource(key = KeyEvent.KEYCODE_DPAD_DOWN)
        map[PadTarget.LEFT] = PadSource(key = KeyEvent.KEYCODE_DPAD_LEFT)
        map[PadTarget.RIGHT] = PadSource(key = KeyEvent.KEYCODE_DPAD_RIGHT)
        return map
    }
}
