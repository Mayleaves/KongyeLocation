package io.virtualapp.delegate;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Build;
import android.util.Log;

import com.lody.virtual.os.VEnvironment;
import com.lody.virtual.os.VUserHandle;

import java.io.File;
import java.lang.reflect.Field;

/** Supply real guest-private paths to native WeCom loggers before Application.onCreate. */
final class WeComStorage extends ContextWrapper {
    private static final String TAG = "WeComStorage";
    private static final String PACKAGE = "com.tencent.wework";
    private final File files;
    private final File cache;

    private WeComStorage(Context base, File files, File cache) {
        super(base);
        this.files = files;
        this.cache = cache;
    }

    static void install(Application app) {
        if (Build.VERSION.SDK_INT < 30 || !PACKAGE.equals(app.getPackageName())) return;
        Context original = app.getBaseContext();
        if (original == null || original instanceof WeComStorage) return;
        try {
            int user = VUserHandle.myUserId();
            GuestDirs dirs = GuestDirs.prepare(VEnvironment.getVirtualPrivateStorageDir(user), PACKAGE);
            if (dirs == null) {
                // A blocked log path must not send the logger back to shared Android/data.
                dirs = GuestDirs.prepare(VEnvironment.getDataUserPackageDirectory(user, PACKAGE),
                        "kongye-private-external");
            }
            if (dirs == null) {
                Log.w(TAG, "Guest directories unavailable");
                return;
            }
            Field base = ContextWrapper.class.getDeclaredField("mBase");
            base.setAccessible(true);
            base.set(app, new WeComStorage(original, dirs.files, dirs.cache));
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "Guest storage unavailable: " + e.getClass().getSimpleName());
        }
    }

    @Override public File getExternalFilesDir(String type) {
        if (type == null || type.isEmpty()) return files;
        return GuestDirs.child(files, type);
    }

    @Override public File[] getExternalFilesDirs(String type) {
        return new File[] { getExternalFilesDir(type) };
    }
    @Override public File getExternalCacheDir() { return cache; }
    @Override public File[] getExternalCacheDirs() { return new File[] { cache }; }
}
