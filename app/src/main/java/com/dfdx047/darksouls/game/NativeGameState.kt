package com.dfdx047.darksouls.game

object NativeGameState {
    @JvmStatic
    private external fun nativeSetPaused(paused: Boolean)

    @JvmStatic
    private external fun nativeFrames(): Long

    @JvmStatic
    private external fun nativeSetCvar(name: String, value: String): Boolean

    @JvmStatic
    private external fun nativeSetVolume(percent: Int)

    @JvmStatic
    private external fun nativeInvokeCommand(name: String, args: String): Boolean

    fun setPaused(paused: Boolean) {
        runCatching { nativeSetPaused(paused) }
    }

    fun frames(): Long = runCatching { nativeFrames() }.getOrDefault(0L)

    fun setCvar(name: String, value: String): Boolean =
        runCatching { nativeSetCvar(name, value) }.getOrDefault(false)

    fun setVolume(percent: Int) {
        runCatching { nativeSetVolume(percent) }
    }

    fun invokeCommand(name: String, args: String = ""): Boolean =
        runCatching { nativeInvokeCommand(name, args) }.getOrDefault(false)
}
