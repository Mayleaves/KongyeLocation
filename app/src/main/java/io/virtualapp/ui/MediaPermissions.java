package io.virtualapp.ui;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

/** Always reads current platform grants; only the first-request completion flag is persisted. */
public final class MediaPermissions {
    private MediaPermissions() { }

    public static String[] requestedPermissions() {
        if (Build.VERSION.SDK_INT >= 34) return new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        if (Build.VERSION.SDK_INT >= 33) return new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO};
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }
    private static boolean granted(Context context, String name) {
        return context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED;
    }
    public static boolean hasAnyAccess(Context context) {
        if (Build.VERSION.SDK_INT >= 33) return granted(context, Manifest.permission.READ_MEDIA_IMAGES)
                || granted(context, Manifest.permission.READ_MEDIA_VIDEO)
                || (Build.VERSION.SDK_INT >= 34 && granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED));
        return granted(context, Manifest.permission.READ_EXTERNAL_STORAGE);
    }
    public static String description(Context context) {
        if (Build.VERSION.SDK_INT < 33) return hasAnyAccess(context) ? "已允许" : "未允许";
        boolean photos = granted(context, Manifest.permission.READ_MEDIA_IMAGES);
        boolean videos = granted(context, Manifest.permission.READ_MEDIA_VIDEO);
        if (photos && videos) return "全部照片和视频";
        if (photos) return "全部照片";
        if (videos) return "全部视频";
        return hasAnyAccess(context) ? "仅部分照片和视频" : "未允许";
    }
    public static void request(Activity activity, int requestCode) {
        activity.requestPermissions(requestedPermissions(), requestCode);
    }
}
