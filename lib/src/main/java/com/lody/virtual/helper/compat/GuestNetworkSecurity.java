package com.lody.virtual.helper.compat;

import android.content.Context;
import android.os.Build;
import android.util.Log;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/** Restores the guest manifest policy instead of retaining the host's captured policy. */
public final class GuestNetworkSecurity {
    public static void apply(Context context) {
        if (Build.VERSION.SDK_INT < 24) return;
        try {
            Class<?> source = Class.forName("android.security.net.config.ConfigSource");
            Class<?> manifest = Class.forName("android.security.net.config.ManifestConfigSource");
            Class<?> configType = Class.forName("android.security.net.config.ApplicationConfig");
            Class<?> policyType = Class.forName("android.security.net.config.ConfigNetworkSecurityPolicy");
            Object config = construct(configType, source, construct(manifest, Context.class, context));
            Object policy = construct(policyType, configType, config);
            Class<?> networkPolicy = Class.forName("libcore.net.NetworkSecurityPolicy");
            Method setConfig = configType.getMethod("setDefaultInstance", configType);
            Method setPolicy = networkPolicy.getMethod("setInstance", networkPolicy);
            setConfig.invoke(null, config);
            setPolicy.invoke(null, policy);
            Log.i("KongyeNetwork", "Applied guest manifest network policy: "
                    + context.getApplicationInfo().packageName);
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w("KongyeNetwork", "Unable to apply guest manifest network policy", error);
        }
    }

    private static Object construct(Class<?> type, Class<?> argumentType, Object argument)
            throws ReflectiveOperationException {
        Constructor<?> constructor = type.getDeclaredConstructor(argumentType);
        constructor.setAccessible(true);
        return constructor.newInstance(argument);
    }
    private GuestNetworkSecurity() { }
}
