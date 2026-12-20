package com.lody.virtual.client.stub;

import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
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
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/**
 * Bridges private virtual-storage file:// and guest FileProvider content:// URIs into
 * host-owned content://<hostPkg>.fileproxy/<token>/<name> URIs so external viewer apps (WPS, PDF viewer,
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
                    if (bridgeSingleIntent(hostContext, inner, userId)) {
                        // createChooser copied grants and clip data before we replaced the URI.
                        setReadOnlyClip(intent, inner.getClipData());
                    }
                    intent.putExtra(Intent.EXTRA_INTENT, inner);
                }
                return;
            }
            bridgeSingleIntent(hostContext, intent, userId);
        } catch (Throwable error) {
            android.util.Log.w("KongyeFileOpen", "Bridge dispatch failed: " + error.getClass().getSimpleName());
        }
    }

    private static boolean bridgeSingleIntent(Context hostContext, Intent intent, int userId) {
        Uri data = intent.getData();
        String mime = intent.getType();
        Uri dataCopy = data != null && needsBridge(hostContext, data, userId)
                ? stageToHostUri(hostContext, data, mime) : null;
        if (dataCopy != null) {
            String resolved = guessMime(dataCopy.getLastPathSegment());
            if (!TextUtils.isEmpty(mime) && !mime.equals("*/*") && !mime.equals("application/octet-stream")) {
                resolved = mime;
            }
            intent.setDataAndType(dataCopy, resolved);
        }
        // Some previewers attach the same item as both data and EXTRA_STREAM.
        Object extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        Uri streamCopy = null;
        if (extra instanceof Uri) {
            Uri stream = (Uri) extra;
            if (stream.equals(data)) streamCopy = dataCopy;
            else if (needsBridge(hostContext, stream, userId)) streamCopy = stageToHostUri(hostContext, stream, mime);
            if (streamCopy != null) intent.putExtra(Intent.EXTRA_STREAM, streamCopy);
        }
        if (dataCopy == null && streamCopy == null) return false;
        ClipData clip = ClipData.newRawUri("", streamCopy != null ? streamCopy : dataCopy);
        if (dataCopy != null && streamCopy != null && !dataCopy.equals(streamCopy))
            clip.addItem(new ClipData.Item(dataCopy));
        setReadOnlyClip(intent, clip);
        return true;
    }

    private static void setReadOnlyClip(Intent intent, ClipData clip) {
        intent.setClipData(clip);
        intent.setFlags(intent.getFlags() & ~(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    private static boolean needsBridge(Context hostContext, Uri uri, int userId) {
        String scheme = uri.getScheme();
        if ("file".equalsIgnoreCase(scheme)) {
            return true;
        }
        if ("content".equalsIgnoreCase(scheme)) {
            String auth = uri.getAuthority();
            if (TextUtils.isEmpty(auth) || auth.startsWith(hostContext.getPackageName() + ".")) {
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
        try {
            File root = new File(hostContext.getCacheDir(), SHARED_DIR);
            String name = extractDisplayName(srcUri, hintMime);
            InputStream input;
            long length;
            if ("file".equalsIgnoreCase(srcUri.getScheme())) {
                String path = srcUri.getPath();
                if (path == null) return null;
                String redirected = NativeEngine.getRedirectedPath(path);
                File file = new File(TextUtils.isEmpty(redirected) ? path : redirected);
                if (!file.exists()) file = new File(path);
                length = file.length();
                input = new FileInputStream(file);
            } else {
                Context guest = VClientImpl.get().getCurrentApplication();
                ContentResolver resolver = (guest != null ? guest : hostContext).getContentResolver();
                AssetFileDescriptor asset = resolver.openAssetFileDescriptor(srcUri, "r");
                if (asset == null) return null;
                try {
                    length = asset.getLength();
                    input = asset.createInputStream(); // Closing the stream closes the descriptor.
                } catch (IOException | RuntimeException e) {
                    asset.close();
                    throw e;
                }
            }
            File copy = SharedFileCache.stage(root, name, input, length);
            return new Uri.Builder().scheme("content").authority(authority(hostContext))
                    .appendPath(copy.getParentFile().getName()).appendPath(copy.getName()).build();
        } catch (IOException | RuntimeException error) {
            android.util.Log.w("KongyeFileOpen", "Stage file failed: " + error.getClass().getSimpleName());
            return null;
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
        name = SharedFileCache.safeName(name);
        if (!name.contains(".") && !TextUtils.isEmpty(hintMime)) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(hintMime);
            if (!TextUtils.isEmpty(ext)) {
                name = name + "." + ext;
            }
        }
        return name;
    }

    private static String guessMime(String name) {
        if (!TextUtils.isEmpty(name)) {
            int dot = name.lastIndexOf('.');
            if (dot >= 0 && dot < name.length() - 1) {
                String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
                String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (!TextUtils.isEmpty(mime)) return mime;
            }
        }
        return "application/octet-stream";
    }

    private File resolveTargetFile(Uri uri, boolean open) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null || !authority(ctx).equals(uri.getAuthority()))
            throw new FileNotFoundException("Invalid link");
        return SharedFileCache.resolve(new File(ctx.getCacheDir(), SHARED_DIR), uri.getPathSegments(), open);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File f = resolveTargetFile(uri, false);
            String[] cols = projection != null && projection.length > 0
                    ? projection
                    : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor mc = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                    row[i] = f.getName();
                } else if (OpenableColumns.SIZE.equals(cols[i])) {
                    row[i] = f.isFile() ? f.length() : null;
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
        if (!"r".equals(mode)) throw new FileNotFoundException("Read-only file");
        return ParcelFileDescriptor.open(resolveTargetFile(uri, true), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
