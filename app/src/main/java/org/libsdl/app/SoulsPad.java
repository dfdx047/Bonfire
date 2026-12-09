package org.libsdl.app;

import android.view.KeyEvent;

/**
 * Comando virtual XInput para os controles por toque de Dark Souls 1 e Dark Souls II.
 * Registra um gamepad virtual diretamente no SDL3 (SDLControllerManager) para que
 * o runtime ReXGlue o receba exatamente como um controle de Xbox 360 no slot 0.
 *
 * Eixos SDL no Android: 0 LX, 1 LY, 2 RX, 3 RY, 4 LT (-1..1), 5 RT (-1..1).
 */
public final class SoulsPad {
    public static final int DEVICE_ID = 0x44460002;

    private static final int BUTTON_MASK = 0x7FFF;
    private static final int AXIS_MASK = 0x003F;

    public interface PcSink {
        void onButton(int keycode, boolean down);
        void onAxis(int axis, float value);
    }

    private static boolean sAttached;
    private static volatile PcSink sPcSink;

    private SoulsPad() {}

    public static synchronized void setPcSink(PcSink sink) {
        sPcSink = sink;
        if (sink != null) {
            sAttached = true;
        } else {
            sAttached = false;
        }
    }

    public static synchronized boolean isAttached() {
        return sAttached || sPcSink != null;
    }

    public static synchronized boolean attach() {
        if (sPcSink != null) {
            sAttached = true;
            return true;
        }
        if (sAttached) {
            return true;
        }
        try {
            SDLControllerManager.nativeAddJoystick(
                    DEVICE_ID,
                    "Bonfire Touch",
                    "souls-touch-pad",
                    0x1209,
                    0xDF05,
                    BUTTON_MASK,
                    6,
                    AXIS_MASK,
                    0,
                    true,
                    false,
                    false,
                    false
            );
            sAttached = true;
            for (int i = 0; i < 4; i++) {
                SDLControllerManager.onNativeJoy(DEVICE_ID, i, 0f);
            }
            SDLControllerManager.onNativeJoy(DEVICE_ID, 4, -1f);
            SDLControllerManager.onNativeJoy(DEVICE_ID, 5, -1f);
            return true;
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    public static synchronized void detach() {
        if (!sAttached) {
            return;
        }
        try {
            SDLControllerManager.nativeRemoveJoystick(DEVICE_ID);
        } catch (UnsatisfiedLinkError ignored) {
        }
        sAttached = false;
    }

    public static void button(int keycode, boolean down) {
        PcSink pc = sPcSink;
        if (pc != null) {
            pc.onButton(keycode, down);
            return;
        }
        if (!sAttached) {
            return;
        }
        if (down) {
            SDLControllerManager.onNativePadDown(DEVICE_ID, keycode, 0);
        } else {
            SDLControllerManager.onNativePadUp(DEVICE_ID, keycode, 0);
        }
    }

    public static void axis(int axis, float value) {
        PcSink pc = sPcSink;
        if (pc != null) {
            pc.onAxis(axis, value);
            return;
        }
        if (!sAttached) {
            return;
        }
        SDLControllerManager.onNativeJoy(DEVICE_ID, axis, value);
    }

    public static final int KEY_A = KeyEvent.KEYCODE_BUTTON_A;
    public static final int KEY_B = KeyEvent.KEYCODE_BUTTON_B;
    public static final int KEY_X = KeyEvent.KEYCODE_BUTTON_X;
    public static final int KEY_Y = KeyEvent.KEYCODE_BUTTON_Y;
    public static final int KEY_LB = KeyEvent.KEYCODE_BUTTON_L1;
    public static final int KEY_RB = KeyEvent.KEYCODE_BUTTON_R1;
    public static final int KEY_BACK = KeyEvent.KEYCODE_BUTTON_SELECT;
    public static final int KEY_START = KeyEvent.KEYCODE_BUTTON_START;
    public static final int KEY_L3 = KeyEvent.KEYCODE_BUTTON_THUMBL;
    public static final int KEY_R3 = KeyEvent.KEYCODE_BUTTON_THUMBR;
    public static final int KEY_UP = KeyEvent.KEYCODE_DPAD_UP;
    public static final int KEY_DOWN = KeyEvent.KEYCODE_DPAD_DOWN;
    public static final int KEY_LEFT = KeyEvent.KEYCODE_DPAD_LEFT;
    public static final int KEY_RIGHT = KeyEvent.KEYCODE_DPAD_RIGHT;
}
