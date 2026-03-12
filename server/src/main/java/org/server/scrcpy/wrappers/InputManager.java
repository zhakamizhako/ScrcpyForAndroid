package org.server.scrcpy.wrappers;

import android.os.IInterface;
import android.view.InputEvent;

import org.server.scrcpy.Ln;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

public final class InputManager {

    public static final int INJECT_INPUT_EVENT_MODE_ASYNC = 0;
    public static final int INJECT_INPUT_EVENT_MODE_WAIT_FOR_RESULT = 1;
    public static final int INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH = 2;

    private final IInterface manager;
    private final Method injectInputEventMethod;

    // android.hardware.input.InputManager (public class) instance and its hidden 3-arg method:
    //   injectInputEvent(InputEvent event, int displayId, int mode)
    // This is what `adb shell input -d <id>` uses internally on Android 10+.
    private static Object publicInputManager;
    private static Method publicInjectWithDisplayMethod;

    static {
        try {
            Class<?> cls = Class.forName("android.hardware.input.InputManager");
            publicInputManager = cls.getMethod("getInstance").invoke(null);
            publicInjectWithDisplayMethod = cls.getDeclaredMethod(
                    "injectInputEvent", InputEvent.class, int.class, int.class);
            publicInjectWithDisplayMethod.setAccessible(true);
            Ln.d("Found android.hardware.input.InputManager.injectInputEvent(event, displayId, mode)");
        } catch (Exception e) {
            Ln.d("3-arg InputManager.injectInputEvent not found: " + e);
        }
    }

    public InputManager(IInterface manager) {
        this.manager = manager;
        try {
            injectInputEventMethod = manager.getClass().getMethod(
                    "injectInputEvent", InputEvent.class, int.class);
        } catch (NoSuchMethodException e) {
            throw new AssertionError(e);
        }
    }

    public boolean injectInputEvent(InputEvent inputEvent, int mode) {
        try {
            return (Boolean) injectInputEventMethod.invoke(manager, inputEvent, mode);
        } catch (InvocationTargetException | IllegalAccessException e) {
            return false;
        }
    }

    /**
     * Inject an input event targeting a specific display.
     *
     * Uses android.hardware.input.InputManager.injectInputEvent(event, displayId, mode) when
     * available (Android 10+), which is the same path used by `adb shell input -d <id>`.
     * Falls back to the 2-arg IInputManager call otherwise.
     */
    public boolean injectInputEvent(InputEvent inputEvent, int displayId, int mode) {
        if (publicInputManager != null && publicInjectWithDisplayMethod != null) {
            try {
                return (Boolean) publicInjectWithDisplayMethod.invoke(
                        publicInputManager, inputEvent, displayId, mode);
            } catch (InvocationTargetException | IllegalAccessException e) {
                Ln.w("Display-aware inject failed, falling back: " + e);
            }
        }
        return injectInputEvent(inputEvent, mode);
    }
}
