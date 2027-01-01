package io.virtualapp.home;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.BooleanSupplier;

/** Host-private, per-package/per-user icons. Picking a picture needs no broad storage permission. */
public final class AppIcons {
    public static final int SIZE = 256;
    private static final int MAX_INPUT_BYTES = 16 * 1024 * 1024;
    private static final int MAX_ICON_BYTES = 512 * 1024;
    private static final int MAX_DECODE_SIZE = 512;

    private AppIcons() { }

    public static Intent pickIntent() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    private static Path path(Context host, String packageName, int userId) {
        CloneNameStore.key(packageName, userId);
        return new File(new File(host.getApplicationInfo().dataDir, "files/kongye_app_icons"),
                "u" + userId + "-" + packageName + ".png").toPath();
    }

    /** Call on a worker. Missing or invalid custom pictures fall back to the app's original icon. */
    public static Drawable load(Context host, String packageName, int userId, Drawable original) {
        Path file = path(host, packageName, userId);
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > MAX_ICON_BYTES) return original;
            try (InputStream input = Files.newInputStream(file)) {
                byte[] encoded = readBounded(input, MAX_ICON_BYTES);
                Bitmap bitmap = decode(encoded);
                return new BitmapDrawable(host.getResources(), bitmap);
            }
        } catch (IOException | RuntimeException invalid) {
            return original;
        }
    }

    /** Copy and normalize the selected picture while the picker grant is valid; never keep its URI. */
    public static void saveFromUri(Context host, String packageName, int userId, Uri uri) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) throw new IOException("请选择系统文件中的图片");
        try (InputStream input = host.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("无法读取这张图片");
            saveFromStream(host, packageName, userId, input);
        }
    }

    static void saveFromStream(Context host, String packageName, int userId, InputStream input) throws IOException {
        Bitmap bitmap = decode(readBounded(input, MAX_INPUT_BYTES));
        try {
            // Recompression deliberately discards any generated-style metadata from a picked image.
            saveBitmap(host, packageName, userId, bitmap, null, new WriteRequest());
        } finally {
            bitmap.recycle();
        }
    }

    /**
     * Call on a worker. A missing icon or an older picture PNG has no editable built-in style.
     * Corrupt/unsupported metadata throws; this method never repairs, removes or changes the icon.
     */
    public static IconStyle loadGeneratedStyle(Context host, String packageName, int userId) throws IOException {
        Path file = path(host, packageName, userId);
        try (InputStream input = Files.newInputStream(file)) {
            return IconPngMetadata.read(readBounded(input, MAX_ICON_BYTES));
        } catch (NoSuchFileException absent) {
            return null;
        }
    }

    /**
     * Explicit worker-only save. The 256px PNG and its bounded editable style commit together.
     * On failure before the atomic replacement the previous icon is untouched. No sidecar/cache.
     */
    public static void saveGenerated(Context host, String packageName, int userId, IconStyle style) throws IOException {
        saveGenerated(host, packageName, userId, style, new WriteRequest());
    }

    static void saveGenerated(Context host, String packageName, int userId, IconStyle style,
                              WriteRequest request) throws IOException {
        CloneNameStore.key(packageName, userId);
        if (style == null) throw new IllegalArgumentException("请选择图标样式");
        style.validateForSave();
        request.checkActive();
        Bitmap bitmap = BuiltInIcons.render(style);
        try {
            saveBitmap(host, packageName, userId, bitmap, style, request);
        } finally {
            bitmap.recycle();
        }
    }

    /** Both URI pictures and generated artwork use this same host-private atomic PNG writer. */
    private static void saveBitmap(Context host, String packageName, int userId, Bitmap bitmap,
                                   IconStyle style, WriteRequest request) throws IOException {
        Path file = path(host, packageName, userId);
        request.checkActive();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("无法保存图标");
        if (output.size() > MAX_ICON_BYTES) throw new IOException("图标文件过大");
        byte[] png = output.toByteArray();
        if (style != null) png = IconPngMetadata.attach(png, style);
        if (png.length > MAX_ICON_BYTES) throw new IOException("图标文件过大");
        request.checkActive();
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "icon-", ".tmp");
        try {
            try (FileOutputStream stream = new FileOutputStream(temporary.toFile())) {
                stream.write(png);
                stream.getFD().sync();
            }
            request.commit(temporary, file);
        } finally {
            // Nothing throwable follows a successful replacement: never report a committed icon as failed.
            if (!request.isCommitted()) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException | RuntimeException cleanupError) {
                    Log.w("KongyeAppIcons", "Unable to remove an uncommitted temporary icon", cleanupError);
                }
            }
        }
    }

    /** One request per save, not a per-clone registry. Only the final rename shares the cancel lock. */
    static final class WriteRequest {
        private final BooleanSupplier targetExists;
        private volatile boolean cancelled;
        private volatile boolean committed;

        WriteRequest() {
            this(null);
        }

        WriteRequest(BooleanSupplier targetExists) {
            this.targetExists = targetExists;
        }

        synchronized boolean cancel() {
            if (committed) return false;
            cancelled = true;
            return true;
        }

        boolean isCommitted() {
            return committed;
        }

        void checkActive() throws InterruptedIOException {
            if (cancelled || Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("图标保存已取消");
            }
        }

        void commit(Path temporary, Path file) throws IOException {
            checkActive();
            // Potential package-manager work stays outside the short cancellation/rename lock.
            if (targetExists != null && !targetExists.getAsBoolean()) throw new IOException("分身已被移除");
            synchronized (this) {
                checkActive();
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                committed = true;
            }
        }
    }

    public static void remove(Context host, String packageName, int userId) throws IOException {
        Files.deleteIfExists(path(host, packageName, userId));
    }

    private static byte[] readBounded(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (read > limit - output.size()) throw new IOException("图片过大，请选择小于 16 MB 的图片");
            output.write(buffer, 0, read);
        }
        if (output.size() == 0) throw new IOException("图片文件为空");
        return output.toByteArray();
    }

    private static Bitmap decode(byte[] encoded) throws IOException {
        Bitmap decoded;
        if (Build.VERSION.SDK_INT >= 28) {
            decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(encoded)),
                    (decoder, info, source) -> {
                        int width = info.getSize().getWidth();
                        int height = info.getSize().getHeight();
                        validateDimensions(width, height);
                        float scale = Math.min(1f, (float) MAX_DECODE_SIZE / Math.max(width, height));
                        decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
        } else {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(encoded, 0, encoded.length, options);
            validateDimensions(options.outWidth, options.outHeight);
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > MAX_DECODE_SIZE) {
                options.inSampleSize *= 2;
            }
            decoded = BitmapFactory.decodeByteArray(encoded, 0, encoded.length, options);
            if (decoded == null) throw new IOException("无法解析这张图片");
            decoded = orientLegacy(decoded, encoded);
        }
        try {
            Bitmap icon = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
            float scale = Math.max((float) SIZE / decoded.getWidth(), (float) SIZE / decoded.getHeight());
            Matrix matrix = new Matrix();
            matrix.setScale(scale, scale);
            matrix.postTranslate((SIZE - decoded.getWidth() * scale) / 2f,
                    (SIZE - decoded.getHeight() * scale) / 2f);
            try {
                new Canvas(icon).drawBitmap(decoded, matrix, new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
                return icon;
            } catch (RuntimeException error) {
                icon.recycle();
                throw error;
            }
        } finally {
            decoded.recycle();
        }
    }

    private static void validateDimensions(int width, int height) {
        if (width <= 0 || height <= 0 || Math.max(width, height) > 32768) {
            throw new IllegalArgumentException("图片尺寸无效或过大");
        }
    }

    private static Bitmap orientLegacy(Bitmap bitmap, byte[] encoded) {
        int orientation;
        try {
            orientation = new ExifInterface(new ByteArrayInputStream(encoded))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException unsupported) {
            return bitmap;
        }
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.setScale(-1f, 1f); break;
            case ExifInterface.ORIENTATION_ROTATE_180: matrix.setRotate(180f); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.setScale(1f, -1f); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: matrix.setRotate(90f); matrix.postScale(-1f, 1f); break;
            case ExifInterface.ORIENTATION_ROTATE_90: matrix.setRotate(90f); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: matrix.setRotate(-90f); matrix.postScale(-1f, 1f); break;
            case ExifInterface.ORIENTATION_ROTATE_270: matrix.setRotate(-90f); break;
            default: return bitmap;
        }
        Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        if (rotated != bitmap) bitmap.recycle();
        return rotated;
    }
}
