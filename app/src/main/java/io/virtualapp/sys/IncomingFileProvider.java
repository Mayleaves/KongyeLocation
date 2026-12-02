package io.virtualapp.sys;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Read-only copies of files explicitly handed to the system share/open entry. */
public final class IncomingFileProvider extends ContentProvider {
    static File root(Context context) { return new File(context.getCacheDir(), "incoming_shares"); }
    static Uri uri(Context context, String token, String name) {
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".incoming")
                .appendPath(token).appendPath(name).build();
    }
    private File resolve(Uri uri) throws FileNotFoundException {
        if (uri == null || uri.getPathSegments().size() != 2) throw new FileNotFoundException("Invalid share");
        String token = uri.getPathSegments().get(0), name = uri.getPathSegments().get(1);
        if (!token.matches("[0-9a-f-]{36}") || name.isEmpty() || name.equals(".") || name.equals("..")
                || name.contains("/") || name.contains("\\")) throw new FileNotFoundException("Invalid share path");
        File file = new File(new File(root(getContext()), token), name);
        if (!file.isFile()) throw new FileNotFoundException("Share expired");
        return file;
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) {
        try {
            resolve(uri);
            File metadata = new File(root(getContext()), uri.getPathSegments().get(0) + ".mime");
            return new String(Files.readAllBytes(metadata.toPath()), StandardCharsets.UTF_8);
        } catch (Exception error) { return "application/octet-stream"; }
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        try {
            File file = resolve(uri);
            String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
            MatrixCursor cursor = new MatrixCursor(columns);
            Object[] row = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) row[i] = file.getName();
                if (OpenableColumns.SIZE.equals(columns[i])) row[i] = file.length();
            }
            cursor.addRow(row);
            return cursor;
        } catch (FileNotFoundException error) { return null; }
    }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read-only share");
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
