package com.lody.virtual.helper.compat;

import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.util.Log;
import java.lang.reflect.Field;

/** Rebind framework target-SDK rules to the guest, retaining explicit process overrides. */
public final class GuestCompatibility {
    public static void apply(ApplicationInfo info) {
        if (Build.VERSION.SDK_INT < 37) return;
        try {
            Class<?> compatibility = Class.forName("android.compat.Compatibility");
            Field callbacksField = compatibility.getDeclaredField("sCallbacks");
            callbacksField.setAccessible(true);
            Object callbacks = callbacksField.get(null);
            Class<?> callbacksType = Class.forName("android.app.AppCompatCallbacks");
            // An unrelated delegate may carry policy of its own; leave it intact.
            if (callbacks == null || callbacks.getClass() != callbacksType) {
                Log.w("KongyeCompat", "Framework compatibility delegate not recognized");
                return;
            }
            Object disabled = field(callbacks, "mDisabledChanges");
            Object enabled = field(callbacks, "mEnabledChanges");
            Object loggable = field(callbacks, "mLoggableChanges");
            boolean report = (Boolean) field(callbacks, "mLogChangeChecksToStatsD");
            callbacksType.getMethod("install", long[].class, long[].class, long[].class, boolean.class, int.class)
                    .invoke(null, disabled, enabled, loggable, report, info.targetSdkVersion);
            Object mutability = compatibility.getMethod("isChangeEnabled", long.class).invoke(null, 160794467L);
            Log.i("KongyeCompat", "guestTargetSdk=" + info.targetSdkVersion + " pendingIntentMutabilityRequired=" + mutability);
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w("KongyeCompat", "Unable to restore guest target-SDK rules", error);
        }
    }
    private static Object field(Object instance, String name) throws ReflectiveOperationException {
        Field field = instance.getClass().getDeclaredField(name); field.setAccessible(true);
        return field.get(instance);
    }
    private GuestCompatibility() { }
}
