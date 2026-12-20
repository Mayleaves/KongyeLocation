package com.kongye.sandboxprobe;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Synthetic, private source in a separate native UID for end-to-end grant testing. */
public final class ShareSourceProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "3".equals(uri.getLastPathSegment()) ? "application/zip" : "text/plain"; }
    private File file(Uri uri) throws FileNotFoundException {
        String id = uri.getLastPathSegment();
        if (!"1".equals(id) && !"2".equals(id) && !"3".equals(id)) throw new FileNotFoundException();
        try {
            if ("3".equals(id)) {
                File zip=new File(getContext().getCacheDir(),"kongye-outgoing-selftest.zip");
                if(!zip.isFile())try(java.util.zip.ZipOutputStream output=new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(zip))){
                    output.putNextEntry(new java.util.zip.ZipEntry("kongye-selftest.txt"));
                    output.write("KONGYE_SYNTHETIC_ZIP".getBytes(StandardCharsets.UTF_8));output.closeEntry();
                }
                return zip;
            }
            File file = new File(getContext().getCacheDir(), "share-probe-" + id + ".txt");
            Files.write(file.toPath(), ("KONGYE_SYNTHETIC_SHARE_" + id).getBytes(StandardCharsets.UTF_8));
            return file;
        } catch (Exception error) { throw new FileNotFoundException(); }
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        try {
            File file = file(uri);
            String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
            MatrixCursor cursor = new MatrixCursor(columns);
            Object[] row = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) row[i] = "3".equals(uri.getLastPathSegment()) ? "kongye-outgoing-selftest.zip" : "空叶分享测试.txt";
                if (OpenableColumns.SIZE.equals(columns[i])) row[i] = file.length();
            }
            cursor.addRow(row); return cursor;
        } catch (Exception error) { return null; }
    }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException();
        ParcelFileDescriptor fd = ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            getContext().revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            android.util.Log.i("KongyeShareProbe", "SOURCE_GRANT_REVOKED");
        }, 500);
        return fd;
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
