package io.virtualapp.dev;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.res.XmlResourceParser;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.util.Log;

import com.lody.virtual.os.VEnvironment;
import com.lody.virtual.os.VUserHandle;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;

/** Keep the external-path declared by WeCom usable after Android/data is redirected
 * separately from the shared volume. No changes to provider exports or URI grants. */
public final class GuestFilePaths {
    private static final String TAG = "KongyeFileOpen";
    private static final String PACKAGE = "com.tencent.wework";
    private static final String AUTHORITY = PACKAGE + ".fileprovider";

    private static final String ALIAS = "kongye_external_files";

    private GuestFilePaths() {}

    public static void install(Application app) {
        if (Build.VERSION.SDK_INT < 30 || !PACKAGE.equals(app.getPackageName())) return;
        try {
            PackageManager pm = app.getPackageManager();
            ProviderInfo provider = pm.resolveContentProvider(AUTHORITY, PackageManager.GET_META_DATA);
            if (provider == null || provider.exported || !provider.grantUriPermissions
                    || !PACKAGE.equals(provider.packageName) || !declaresVolume(pm, provider)) return;
            Class<?> type = app.getClassLoader().loadClass("androidx.core.content.FileProvider");
            Method uriFor = type.getMethod("getUriForFile", Context.class, String.class, File.class);
            File volume = Environment.getExternalStorageDirectory();
            // Populate the provider's own strategy first. Only operate on its existing
            // mapping for this exact authority and guest class loader.
            uriFor.invoke(null, app, AUTHORITY, new File(volume, "kongye-path-test.zip"));
            Object strategy = strategy(type);
            if (strategy == null) {
                Log.w(TAG, "no matching volume strategy");
                return;
            }
            File logical = new File(volume, "Android/data/" + PACKAGE + "/files");
            File userStorage = VEnvironment.getVirtualPrivateStorageDir(VUserHandle.myUserId()).getCanonicalFile();
            File physical = new File(userStorage, PACKAGE + "/files");
            // Resolve the host user directory first (/data/user/0 can alias /data/data).
            // Reject symlinks below it, other guests and unexpected volume layouts.
            if (!physical.isDirectory() || !physical.equals(physical.getCanonicalFile())
                    || !physical.equals(logical.getCanonicalFile())) return;
            File sample = new File(logical, "kongye-path-test.zip");
            if (!canResolve(uriFor, app, new File(physical, sample.getName()))) {
                Method register = null;
                for (Method method : strategy.getClass().getDeclaredMethods()) {
                    Class<?>[] args = method.getParameterTypes();
                    if (args.length == 2 && args[0] == String.class && args[1] == File.class
                            && method.getReturnType() == void.class && !Modifier.isStatic(method.getModifiers())) {
                        if (register != null) return;
                        register = method;
                    }
                }
                if (register == null) {
                    Log.w(TAG, "unsupported volume strategy");
                    return;
                }
                register.setAccessible(true);
                register.invoke(strategy, ALIAS, physical);
            }
            if (!canResolve(uriFor, app, sample)) Log.w(TAG, "Volume alias unavailable");
        } catch (Exception | LinkageError error) {
            Throwable cause = error.getCause() == null ? error : error.getCause();
            Log.w(TAG, "volume mapping skipped: " + cause.getClass().getSimpleName());
        }
    }

    private static boolean canResolve(Method method, Context context, File file) throws Exception {
        try {
            Uri result = (Uri) method.invoke(null, context, AUTHORITY, file);
            return result != null && AUTHORITY.equals(result.getAuthority());
        } catch (java.lang.reflect.InvocationTargetException failure) {
            if (failure.getCause() instanceof IllegalArgumentException) return false;
            throw failure;
        }
    }

    private static Object strategy(Class<?> type) throws Exception {
        for (Field field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || !Map.class.isAssignableFrom(field.getType())) continue;
            field.setAccessible(true);
            Map<?, ?> cache = (Map<?, ?>) field.get(null);
            if (cache != null) synchronized (cache) {
                Object entry = cache.get(AUTHORITY);
                if (entry != null && entry.getClass().getEnclosingClass() == type) return entry;
            }
        }
        return null;
    }

    private static boolean declaresVolume(PackageManager pm, ProviderInfo provider) throws Exception {
        boolean volume = false;
        try (XmlResourceParser xml = provider.loadXmlMetaData(pm,"android.support.FILE_PROVIDER_PATHS")) {
            if (xml == null) return false;
            while (xml.next() != XmlResourceParser.END_DOCUMENT) {
                if (xml.getEventType() != XmlResourceParser.START_TAG) continue;
                if (ALIAS.equals(xml.getAttributeValue(null, "name"))) return false;
                if ("external-path".equals(xml.getName()) && ".".equals(xml.getAttributeValue(null, "path"))) volume = true;
            }
        }
        return volume;
    }
}
