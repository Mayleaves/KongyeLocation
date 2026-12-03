package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.provider.OpenableColumns;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** Delays reads until the original sender has revoked its grant. */
public final class ShareReceiverActivity extends Activity {
    private final Handler handler = new Handler();
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView status = new TextView(this); status.setTextSize(20); status.setPadding(24, 80, 24, 24);
        status.setText("等待来源权限撤销后读取…"); setContentView(status);
        handler.postDelayed(() -> {
            try {
                Intent intent = getIntent();
                ArrayList<Uri> uris = new ArrayList<>();
                if (Intent.ACTION_VIEW.equals(intent.getAction())) uris.add(intent.getData());
                else if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                else if (intent.hasExtra(Intent.EXTRA_STREAM)) uris.add(intent.getParcelableExtra(Intent.EXTRA_STREAM));
                if (uris == null) throw new IllegalStateException();
                StringBuilder contents = new StringBuilder();
                for (int i = 0; i < uris.size(); i++) {
                    Uri uri = uris.get(i);
                    if (!"com.kongye.sandbox.incoming".equals(uri.getAuthority())) throw new IllegalStateException("Original URI leaked");
                    try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                        if (cursor == null || !cursor.moveToFirst() || !"空叶分享测试.txt".equals(cursor.getString(0))) throw new IllegalStateException("Filename mismatch");
                    }
                    if (!"text/plain".equals(getContentResolver().getType(uri))) throw new IllegalStateException("Mime mismatch");
                    try (InputStream in = getContentResolver().openInputStream(uri); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[256]; int count;
                        while ((count = in.read(buffer)) != -1) bytes.write(buffer, 0, count);
                        String content = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
                        if (!content.equals("KONGYE_SYNTHETIC_SHARE_" + (i + 1))) throw new IllegalStateException("Content mismatch");
                        contents.append(content).append('\n');
                    }
                }
                if (uris.isEmpty() && !"空叶分享文字自检".contentEquals(intent.getCharSequenceExtra(Intent.EXTRA_TEXT))) throw new IllegalStateException("Text mismatch");
                String message = "SHARE_PASS files=" + uris.size() + " action=" + intent.getAction() + " task=" + getTaskId();
                android.util.Log.i("KongyeShareProbe", message);
                status.setText("分享接收通过\n" + message + "\n" + contents);
            } catch (Exception error) {
                status.setText("分享接收失败：" + error);
                android.util.Log.e("KongyeShareProbe", "SHARE_FAIL", error);
            }
        }, 3000);
    }
    @Override public void onDestroy() { handler.removeCallbacksAndMessages(null); super.onDestroy(); }
}
