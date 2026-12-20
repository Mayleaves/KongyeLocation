package com.lody.virtual.helper.compat;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Log;
import android.webkit.MimeTypeMap;
import com.lody.virtual.client.NativeEngine;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.hook.base.MethodProxy;
import com.lody.virtual.os.VEnvironment;
import java.io.*;
import java.util.Locale;

/** Publishes only an explicitly scanned gallery file, never app-private chat/cache folders. */
public final class PublicMediaBridge {
    private static final java.util.concurrent.Executor WORKER = new java.util.concurrent.ThreadPoolExecutor(1, 1,
            30, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(64), runnable -> {
                Thread thread = new Thread(runnable, "KongyeSavedMedia");thread.setDaemon(true);return thread;
            }, new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());
    private PublicMediaBridge() { }
    public static void publishAsync(String path, int userId) { WORKER.execute(() -> publish(path,userId)); }
    public static synchronized Uri publish(String path, int userId) {
        if (Build.VERSION.SDK_INT < 29 || path == null || MethodProxy.getAppPkg() == null) return null;
        Uri inserted = null;
        ContentResolver resolver = VirtualCore.get().getContext().getContentResolver();
        try {
            File root = VEnvironment.getVirtualStorageDir(MethodProxy.getAppPkg(), userId);
            if (root == null) return null;
            String base = root.getCanonicalPath() + File.separator;
            File source = new File(NativeEngine.getRedirectedPath(path)).getCanonicalFile();
            String physical = source.getPath();
            if (!physical.startsWith(base) || !source.isFile()) return null;
            String relative = physical.substring(base.length());
            if (!(relative.startsWith("DCIM/") || relative.startsWith("Pictures/") || relative.startsWith("Movies/"))) return null;
            for (String segment : relative.split("/")) if (segment.startsWith(".")) return null;
            String name = source.getName();
            int dot = name.lastIndexOf('.');
            String mime = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot+1).toLowerCase(Locale.ROOT));
            if (mime == null || !(mime.startsWith("image/") || mime.startsWith("video/"))) return null;
            Context host = VirtualCore.get().getContext();
            SharedPreferences journal = host.getSharedPreferences("public_media_bridge", Context.MODE_PRIVATE);
            String key = physical + "|" + source.lastModified() + "|" + source.length();
            String existing = journal.getString(key, null);
            if (existing != null) {
                // The owner can still query an unpublished row left by an earlier scan.
                Uri cached = Uri.parse(existing);
                try (Cursor cursor = resolver.query(cached,
                        new String[]{MediaStore.MediaColumns.IS_PENDING}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)
                            && cursor.getInt(0) == 0) return cached;
                } catch (RuntimeException ignored) { }
                // Forget stale entries without deleting anything from an earlier call.
                journal.edit().remove(key).apply();
            }
            String folder = relative.substring(0, relative.lastIndexOf('/')+1);
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, folder);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri collection = mime.startsWith("image/") ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            inserted = resolver.insert(collection, values);
            if (inserted == null) return null;
            try (InputStream input = new FileInputStream(source); OutputStream output = resolver.openOutputStream(inserted, "w")) {
                if (output == null) throw new IOException("No media output stream");
                byte[] bytes = new byte[32768];
                int count;
                while ((count = input.read(bytes)) != -1) output.write(bytes,0,count);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(inserted, ready, null, null) != 1) {
                throw new IOException("MediaStore did not publish the inserted item");
            }
            journal.edit().putString(key, inserted.toString()).apply();
            Log.i("KongyePublicMedia", "Published explicitly saved " + (mime.startsWith("image/") ? "image" : "video"));
            return inserted;
        } catch (IOException | RuntimeException error) {
            if (inserted != null) try { resolver.delete(inserted,null,null); } catch (RuntimeException ignored) { }
            Log.w("KongyePublicMedia", "Unable to publish saved media: " + error.getClass().getSimpleName());
            return null;
        }
    }
}
