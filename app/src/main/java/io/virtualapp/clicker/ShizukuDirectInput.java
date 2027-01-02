package io.virtualapp.clicker;

import android.os.Build;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.MotionEvent;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Fixed synchronous input in the authorized shell user-service, never the host app process. */
final class ShizukuDirectInput {
    static final int UNAVAILABLE = 0;
    static final int WINDOW_CHECKED = 1;
    static final int TARGET_UID = 2;
    // Confirm handling of each event before the next pointer pair. The user-service's
    // independent operation watchdog bounds a frozen app's platform wait.
    private static final int WAIT_FOR_FINISHED = 2;
    private final Object manager;
    private final Method inject;
    private final boolean targeted;

    private ShizukuDirectInput(Object manager, Method inject, boolean targeted) {
        this.manager = manager;
        this.inject = inject;
        this.targeted = targeted;
    }

    static ShizukuDirectInput discover() {
        // Shizuku's user-service is a shell/root app_process, with no non-SDK API restrictions.
        // Probe before any gesture. Never switch transports after a possibly submitted event.
        for (String name : new String[]{"android.hardware.input.InputManagerGlobal", "android.hardware.input.InputManager"}) {
            try {
                Class<?> type = Class.forName(name);
                Method instance = type.getDeclaredMethod("getInstance");
                instance.setAccessible(true);
                Object manager = instance.invoke(null);
                if (manager == null) continue;
                // Android 13's three-argument implementation can retry a target mismatch
                // without a target UID for shell callers. Only Android 14+ is reported as
                // UID-targeted; older APIs keep the mandatory fresh window proof above input.
                if (Build.VERSION.SDK_INT >= 34) {
                    try {
                        Method inject = type.getDeclaredMethod("injectInputEvent", InputEvent.class, int.class, int.class);
                        inject.setAccessible(true);
                        return new ShizukuDirectInput(manager, inject, true);
                    } catch (NoSuchMethodException customizedRom) {
                        // A ROM without targeted injection retains window-checked input.
                    }
                }
                Method inject = type.getDeclaredMethod("injectInputEvent", InputEvent.class, int.class);
                inject.setAccessible(true);
                return new ShizukuDirectInput(manager, inject, false);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
                // ROMs without this API retain the pre-selected, window-verified shell path.
            }
        }
        return new ShizukuDirectInput(null, null, false);
    }

    int capabilities() {
        return inject == null ? UNAVAILABLE : targeted ? TARGET_UID : WINDOW_CHECKED;
    }

    boolean tap(int x, int y, int pressMs, int targetUid) {
        if (inject == null) return false;
        boolean completed = ClickerTapSequence.tap(new ClickerTapSequence.Clock() {
            @Override public long now() { return SystemClock.uptimeMillis(); }
            @Override public void waitMs(int milliseconds) { SystemClock.sleep(milliseconds); }
        }, this::send, x, y, pressMs, targetUid);
        // Old ViewRoot input batching can acknowledge UP before its posted click runs.
        // Let one legacy display frame settle instead of cancelling that click with a
        // new DOWN. This is completion settling, not a retry or a changed press duration.
        if (completed && Build.VERSION.SDK_INT < 30) SystemClock.sleep(16L);
        return completed;
    }

    private boolean send(int action, long downTime, long eventTime, int x, int y, int targetUid) {
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        pointer.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coordinates = new MotionEvent.PointerCoords();
        coordinates.x = x;
        coordinates.y = y;
        coordinates.pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        coordinates.size = 1f;
        MotionEvent event = MotionEvent.obtain(downTime, eventTime, action, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coordinates},
                0, 0, 1f, 1f, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            Object accepted = targeted ? inject.invoke(manager, event, WAIT_FOR_FINISHED, targetUid)
                    : inject.invoke(manager, event, WAIT_FOR_FINISHED);
            return Boolean.TRUE.equals(accepted);
        } catch (InvocationTargetException failed) {
            if (failed.getCause() instanceof InterruptedException) Thread.currentThread().interrupt();
            return false;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) {
            return false;
        } finally {
            event.recycle();
        }
    }
}
