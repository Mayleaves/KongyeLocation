package io.virtualapp.home;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

/** Use a host context: guest processes must read the host's names, not guest data. */
public final class AppNames {
    private static final String TAG = "KongyeAppNames";
    private static final String FILE_NAME = "kongye_app_names.properties";

    private AppNames() { }

    private static CloneNameStore store(Context host) {
        // Build the host path without Context.getFilesDir() probing intercepted guest access hooks.
        File files = new File(host.getApplicationInfo().dataDir, "files");
        return new CloneNameStore(new File(files, FILE_NAME));
    }

    public static CloneNameStore.Snapshot appearance(Context host) {
        try {
            return store(host).readSnapshot();
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "Unable to read app names", error);
            return new CloneNameStore.Snapshot(Collections.emptyMap(), Collections.emptySet());
        }
    }

    public static Map<String, String> snapshot(Context host) {
        return appearance(host).names;
    }

    public static String label(Context host, String packageName, int userId, String originalName) {
        return CloneNameStore.label(snapshot(host), packageName, userId, originalName);
    }

    public static String displayName(Context host, String packageName, int userId, String originalName) {
        return appearance(host).displayName(packageName, userId, originalName);
    }

    public static void set(Context host, String packageName, int userId, String name) throws IOException {
        store(host).set(packageName, userId, name);
    }

    public static void setDisplay(Context host, String packageName, int userId, String name,
                                  boolean showNumber) throws IOException {
        store(host).setDisplay(packageName, userId, name, showNumber);
    }

    public static void remove(Context host, String packageName, int userId) throws IOException {
        store(host).remove(packageName, userId);
    }

    public static void restore(Context host, Map<String, String> names) throws IOException {
        store(host).replaceAll(names);
    }

    public static void restore(Context host, Map<String, String> names, Set<String> numbered) throws IOException {
        store(host).replaceAll(names, numbered);
    }
}
