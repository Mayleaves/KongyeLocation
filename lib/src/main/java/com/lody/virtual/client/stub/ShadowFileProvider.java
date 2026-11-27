package com.lody.virtual.client.stub;

import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.webkit.MimeTypeMap;

import com.lody.virtual.client.NativeEngine;
import com.lody.virtual.client.VClientImpl;
import com.lody.virtual.client.ipc.VPackageManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Bridges private virtual-storage file:// and guest FileProvider content:// URIs into
 * host-owned content://<hostPkg>.fileproxy/<name> URIs so external viewer apps (WPS, PDF viewer,
 * Gallery, Share sheets) can seamlessly open documents & images from sandboxed apps.
 */
public class ShadowFileProvider extends ContentProvider {

    private static final String SHARED_DIR = "kongye_shared_files";

    public static String authority(Context hostContext) {
        return hostContext.getPackageName() + ".fileproxy";
    }

    public static void bridgeExternalIntent(Context hostContext, Intent intent, int userId) {
        if (hostContext == null || intent == null) return;
        try {
            if (Intent.ACTION_CHOOSER.equals(intent.getAction())) {
                Intent inner = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (inner != null) {
                    bridgeSingleIntent(hostContext, inner, userId);
                    intent.putExtra(Intent.EXTRA_INTENT, inner);
                }
                return;
            }
            bridgeSingleIntent(hostContext, intent, userId);
        } catch (Throwable ignored) {
        }
    }

    private static void bridgeSingleIntent(Context hostContext, Intent intent, int userId) {
        Uri data = intent.getData();
        String mime = intent.getType();
        if (data != null && needsBridge(hostContext, data, userId)) {
            Uri bridged = stageToHostUri(hostContext, data, mime);
            if (bridged != null) {
                String resolvedMime = !TextUtils.isEmpty(mime) ? mime : guessMime(bridged.getLastPathSegment());
                intent.setDataAndType(bridged, resolvedMime);
                intent.setClipData(ClipData.newRawUri("", bridged));
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
        }
        Object streamObj = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (streamObj instanceof Uri) {
            Uri streamUri = (Uri) streamObj;
            if (needsBridge(hostContext, streamUri, userId)) {
                Uri bridged = stageToHostUri(hostContext, streamUri, mime);
                if (bridged != null) {
                    intent.putExtra(Intent.EXTRA_STREAM, bridged);
                    intent.setClipData(ClipData.newRawUri("", bridged));
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                }
            }
        }
    }

    private static boolean needsBridge(Context hostContext, Uri uri, int userId) {
        String scheme = uri.getScheme();
        if ("file".equalsIgnoreCase(scheme)) {
            return true;
        }
        if ("content".equalsIgnoreCase(scheme)) {
            String auth = uri.getAuthority();
            if (TextUtils.isEmpty(auth) || auth.startsWith(hostContext.getPackageName())) {
                return false;
            }
            try {
                if (VPackageManager.get().resolveContentProvider(auth, 0, userId) != null) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static Uri stageToHostUri(Context hostContext, Uri srcUri, String hintMime) {
        InputStream in = null;
        OutputStream out = null;
        try {
            File outDir = new File(hostContext.getCacheDir(), SHARED_DIR);
            //noinspection ResultOfMethodCallIgnored
            outDir.mkdirs();
            pruneOldFiles(outDir);

            String fileName = extractDisplayName(srcUri, hintMime);
            File dstFile = new File(outDir, fileName);

            if ("file".equalsIgnoreCase(srcUri.getScheme())) {
                String path = srcUri.getPath();
                if (path == null) return null;
                String redir = NativeEngine.getRedirectedPath(path);
                File srcFile = new File(!TextUtils.isEmpty(redir) ? redir : path);
                if (!srcFile.exists()) srcFile = new File(path);
                in = new FileInputStream(srcFile);
            } else {
                Context guestApp = VClientImpl.get().getCurrentApplication();
                ContentResolver cr = guestApp != null
                        ? guestApp.getContentResolver()
                        : hostContext.getContentResolver();
                in = cr.openInputStream(srcUri);
            }
            if (in == null) return null;

            out = new FileOutputStream(dstFile);
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
            //noinspection ResultOfMethodCallIgnored
            dstFile.setReadable(true, false);

            return new Uri.Builder()
                    .scheme("content")
                    .authority(authority(hostContext))
                    .appendPath(dstFile.getName())
                    .build();
        } catch (Throwable ignored) {
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
            try { if (out != null) out.close(); } catch (Throwable ignored) {}
        }
    }

    private static String extractDisplayName(Uri uri, String hintMime) {
        String name = null;
        try {
            if ("content".equalsIgnoreCase(uri.getScheme())) {
                Context guestApp = VClientImpl.get().getCurrentApplication();
                if (guestApp != null) {
                    Cursor c = guestApp.getContentResolver().query(
                            uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
                    if (c != null) {
                        try {
                            if (c.moveToFirst()) {
                                name = c.getString(0);
                            }
                        } finally {
                            c.close();
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (TextUtils.isEmpty(name)) {
            name = uri.getLastPathSegment();
        }
        if (TextUtils.isEmpty(name)) {
            name = "file_" + (System.currentTimeMillis() % 100000);
        }
        name = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (!name.contains(".") && !TextUtils.isEmpty(hintMime)) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(hintMime);
            if (!TextUtils.isEmpty(ext)) {
                name = name + "." + ext;
            }
        }
        return name;
    }

    private static void pruneOldFiles(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length < 16) return;
        long cutoff = System.currentTimeMillis() - 12L * 3600L * 1000L;
        for (File f : files) {
            if (f.isFile() && f.lastModified() < cutoff) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private static String guessMime(String name) {
        if (!TextUtils.isEmpty(name)) {
            int dot = name.lastIndexOf('.');
            if (dot >= 0 && dot < name.length() - 1) {
                String ext = name.substring(dot + 1).toLowerCase();
                String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (!TextUtils.isEmpty(mime)) return mime;
            }
        }
        return "application/octet-stream";
    }

    private File resolveTargetFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) throw new FileNotFoundException("Invalid context");
        String seg = uri.getLastPathSegment();
        if (TextUtils.isEmpty(seg) || seg.contains("..") || seg.contains("/")) {
            throw new FileNotFoundException("Invalid path");
        }
        File dir = new File(ctx.getCacheDir(), SHARED_DIR);
        File target = new File(dir, seg);
        if (!target.exists() || !target.isFile()) {
            throw new FileNotFoundException("Not found: " + seg);
        }
        return target;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File f = resolveTargetFile(uri);
            String[] cols = projection != null && projection.length > 0
                    ? projection
                    : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor mc = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                    row[i] = f.getName();
                } else if (OpenableColumns.SIZE.equals(cols[i])) {
                    row[i] = f.length();
                }
            }
            mc.addRow(row);
            return mc;
        } catch (Throwable e) {
            return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        return guessMime(uri != null ? uri.getLastPathSegment() : null);
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolveTargetFile(uri);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
