// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.controls

import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dfdx047.bonfire.R
import com.dfdx047.bonfire.data.LauncherPrefs
import com.dfdx047.bonfire.ui.components.Level
import com.dfdx047.bonfire.ui.components.StatusLine
import com.dfdx047.bonfire.ui.theme.DarkSoulsTheme

class PadMapperActivity : AppCompatActivity() {
    private var activeDevice by mutableStateOf<InputDevice?>(null)
    private var mapping by mutableStateOf<PadMap>(emptyMap())
    private var listeningTarget by mutableStateOf<PadTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshPads()
        val prefs = LauncherPrefs(this)
        setContent {
            DarkSoulsTheme(prefs.themeMode, prefs.darkMode) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { finish() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                            }
                            Text(stringResource(R.string.mapper_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            val d = activeDevice
                            if (d != null) {
                                OutlinedButton(onClick = {
                                    PadMapper.clear(d)
                                    mapping = PadMapper.auto(d)
                                    listeningTarget = null
                                }) { Text(stringResource(R.string.mapper_reset)) }
                            }
                        }

                        val d = activeDevice
                        if (d == null) {
                            StatusLine(stringResource(R.string.mapper_no_pad), Level.WARN)
                        } else {
                            Text(d.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            listeningTarget?.let { t ->
                                StatusLine(stringResource(R.string.mapper_press_any, t.label), Level.WARN)
                            }
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(PadTarget.entries) { target ->
                                    val src = mapping[target]
                                    val isListening = listeningTarget == target
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (isListening) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceContainer,
                                        ),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(target.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                            Text(src?.label ?: "—", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                            Spacer(Modifier.width(12.dp))
                                            FilledTonalButton(onClick = { listeningTarget = target }) {
                                                Text(if (isListening) "…" else "Definir")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun refreshPads() {
        val pad = PadMapper.pads().firstOrNull()
        activeDevice = pad
        mapping = if (pad != null) PadMapper.load(pad) ?: PadMapper.auto(pad) else emptyMap()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val t = listeningTarget
        val d = activeDevice
        if (t != null && d != null && event.action == KeyEvent.ACTION_DOWN && event.keyCode != KeyEvent.KEYCODE_BACK) {
            val next = mapping + (t to PadSource(key = event.keyCode))
            mapping = next
            PadMapper.save(d, next)
            listeningTarget = null
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        val t = listeningTarget
        val d = activeDevice
        if (t != null && d != null && ev.action == MotionEvent.ACTION_MOVE) {
            val axes = intArrayOf(
                MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER,
                MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS,
                MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y,
            )
            for (axis in axes) {
                val v = ev.getAxisValue(axis)
                if (v > 0.6f || v < -0.6f) {
                    val sign = if (v > 0) 1 else -1
                    val next = mapping + (t to PadSource(axis = axis, sign = sign))
                    mapping = next
                    PadMapper.save(d, next)
                    listeningTarget = null
                    return true
                }
            }
        }
        return super.dispatchGenericMotionEvent(ev)
    }
}
