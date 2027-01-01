// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.ds3

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import java.lang.ref.WeakReference

/**
 * A ponta do app do caminho de quadros do DS3 (libbbpresent.so, app/src/ds3/bbpresent/bbpresent.c, copia do DS3
 * Recomp com o JNI do Bonfire): escuta o socket, recebe AHardwareBuffers do processo do jogo e os mostra num
 * ASurfaceControl filho do SurfaceView. Mesmo papel do BbPresent.java do DS3 Recomp.
 */
object BbPresent {
    @Volatile private var loaded = false
    private var used = false
    private var callback: SurfaceHolder.Callback? = null
    private var attached: SurfaceHolder? = null
    private var displays: DisplayManager? = null
    private var rotationListener: DisplayManager.DisplayListener? = null
    private var host: WeakReference<Activity>? = null
    private var lastRotation = -1

    @JvmStatic private external fun nativeStart(socketPath: String): String
    @JvmStatic private external fun nativeSetSurface(surface: Surface?)
    @JvmStatic private external fun nativeFrames(): Long
    @JvmStatic private external fun nativeFrameTimes(out: LongArray): Int
    @JvmStatic private external fun nativeSetHold(hold: Boolean)
    @JvmStatic private external fun nativeSetRotation(degrees: Int)
    @JvmStatic private external fun nativeShutdown()

    @Synchronized
    fun start(holder: SurfaceHolder, socketPath: String): String {
        if (!loaded) { System.loadLibrary("bbpresent"); loaded = true }
        val result = nativeStart(socketPath)
        used = true
        if (result != "present running") return result
        attached?.let { h -> callback?.let { h.removeCallback(it) } }
        attached = holder
        val cb = object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) = setSurface(h.surface)
            override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, height: Int) {}
            override fun surfaceDestroyed(h: SurfaceHolder) = setSurface(null)
        }
        callback = cb
        holder.addCallback(cb)
        setSurface(if (holder.surface.isValid) holder.surface else null)
        return "bridge running: $socketPath"
    }

    @Synchronized private fun setSurface(s: Surface?) = nativeSetSurface(s)

    @Synchronized fun setHold(hold: Boolean) { if (used) nativeSetHold(hold) }

    @Synchronized
    fun watchRotation(activity: Activity) {
        if (!used) return
        host = WeakReference(activity)
        if (rotationListener == null) {
            displays = activity.applicationContext.getSystemService(DisplayManager::class.java)
            rotationListener = object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(id: Int) = updateRotation()
                override fun onDisplayRemoved(id: Int) = updateRotation()
                override fun onDisplayChanged(id: Int) = updateRotation()
            }.also { displays?.registerDisplayListener(it, Handler(Looper.getMainLooper())) }
        }
        updateRotation()
    }

    @Synchronized
    fun updateRotation() {
        val a = host?.get() ?: return
        if (!used) return
        val d = runCatching { a.display }.getOrNull() ?: return
        val deg = when (d.rotation) { Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0 }
        if (deg == lastRotation) return
        lastRotation = deg
        nativeSetRotation(deg)
    }

    fun frames(): Long = if (used) nativeFrames() else 0L

    /** Os instantes (System.nanoTime) de chegada dos ultimos quadros, do mais antigo ao mais novo. */
    fun frameTimes(out: LongArray): Int = if (used) nativeFrameTimes(out) else 0

    @Synchronized
    fun stop() {
        rotationListener?.let { displays?.unregisterDisplayListener(it) }
        rotationListener = null
        attached?.let { h -> callback?.let { h.removeCallback(it) } }
        attached = null; callback = null
        if (used) nativeShutdown()
        used = false
    }
}
