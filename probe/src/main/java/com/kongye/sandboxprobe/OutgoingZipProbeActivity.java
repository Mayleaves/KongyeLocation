package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

/** Opens only a self-generated ZIP in the native file previewer; never extracts or sends files. */
public final class OutgoingZipProbeActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        text.setText("自建 ZIP 外部只读预览测试");
        setContentView(text);
        if (state != null) return;
        try {
            Uri source = Uri.parse("content://" + getPackageName() + ".shareprobe/3");
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(source, "application/zip")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            view.setClipData(ClipData.newRawUri("self-test ZIP", source));
            ComponentName preview = null;
            ComponentName onePlus = new ComponentName("com.coloros.filemanager",
                    "com.filemanager.compresspreview.ui.CompressPreviewActivity");
            // Xiaomi File Manager asks for an extraction destination. Prefer the local
            // viewer when present so the probe can verify the entry list without extracting.
            ComponentName xiaomiViewer = new ComponentName("com.android.browser",
                    "com.android.browser.filemanager.extract.UnExtractedFilePreviewActivity");
            ComponentName xiaomiFiles = new ComponentName("com.android.fileexplorer",
                    "com.android.fileexplorer.activity.ExtractFileActivity");
            java.util.List<ResolveInfo> handlers = getPackageManager().queryIntentActivities(
                    view, PackageManager.MATCH_DEFAULT_ONLY);
            for (ResolveInfo handler : handlers) {
                if (handler.activityInfo == null) continue;
                if (getPackageName().equals(handler.activityInfo.packageName)) {
                    throw new IllegalStateException("Probe intercepted ZIP");
                }
                ComponentName component = new ComponentName(handler.activityInfo.packageName, handler.activityInfo.name);
                if (onePlus.equals(component) || xiaomiViewer.equals(component)
                        || (preview == null && xiaomiFiles.equals(component))) preview = component;
            }
            Log.i("KongyeZipProbe", "ZIP handlers=" + handlers.size() + " nativePreview=" + preview);
            if (handlers.isEmpty()) throw new IllegalStateException("No ZIP viewer");
            if (preview != null) view.setComponent(preview);
            else view = Intent.createChooser(view, "选择应用预览自建 ZIP");
            startActivity(view);
            Log.i("KongyeZipProbe", "VIEW dispatched self-generated ZIP");
        } catch (RuntimeException error) {
            String failure = "FAIL " + error.getClass().getSimpleName();
            Log.e("KongyeZipProbe", failure);
            text.setText(failure);
        }
    }
}
