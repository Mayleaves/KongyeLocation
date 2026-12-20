package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;

/** Same component and action, new extras on each call. All fixture data stays in memory. */
public final class RepeatPreviewActivity extends Activity {
    private static final String TAG = "KongyeRepeatTest";
    private static final int COUNT = 6;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView web;
    private TextView status;
    private int step;
    private boolean done;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        step = getIntent().getIntExtra("preview", 0);
        if (step > 0) {
            if ((step & 1) == 1) showPng();
            else showTable();
            return;
        }
        status = new TextView(this);
        status.setPadding(36, 140, 36, 36);
        status.setTextSize(18);
        setContentView(status);
        handler.postDelayed(() -> next(), 350);
    }

    private void next() {
        if (done || isFinishing()) return;
        if (step == COUNT) {
            report("PASS 3 PNG + 3 offline tables");
            return;
        }
        step++;
        status.setText("连续预览测试 " + step + "/" + COUNT);
        handler.postDelayed(() -> report("TIMEOUT preview " + step), 10000);
        startActivityForResult(new Intent(this, RepeatPreviewActivity.class).putExtra("preview", step), step);
    }

    private void showPng() {
        int color = 0xff002244 | (step << 16);
        Bitmap source = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        source.eraseColor(color);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        source.compress(Bitmap.CompressFormat.PNG, 100, bytes);
        Bitmap copy = BitmapFactory.decodeByteArray(bytes.toByteArray(), 0, bytes.size());
        ImageView view = new ImageView(this);
        view.setImageBitmap(copy);
        setContentView(view);
        view.postDelayed(() -> complete(copy != null && copy.getPixel(0, 0) == color
                && view.getWidth() > 0 && view.getHeight() > 0), 350);
    }

    private void showTable() {
        web = new WebView(this);
        web.getSettings().setBlockNetworkLoads(true);
        String title = "Sheet-" + step;
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                handler.postDelayed(() -> complete(title.equals(view.getTitle()) && view.getContentHeight() > 0), 300);
            }
        });
        setContentView(web);
        web.loadData("<title>" + title + "</title><table><tr><td>" + step
                + "</td></tr></table>", "text/html", "UTF-8");
    }

    private void complete(boolean valid) {
        if (done || isFinishing() || isDestroyed()) return;
        done = true;
        setResult(valid ? RESULT_OK : RESULT_CANCELED, new Intent().putExtra("received", step));
        finish();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (done) return;
        handler.removeCallbacksAndMessages(null);
        if (request != step || result != RESULT_OK || data == null || data.getIntExtra("received", -1) != step) {
            report("FAIL preview " + step);
            return;
        }
        handler.postDelayed(() -> next(), 180);
    }

    private void report(String message) {
        done = true;
        status.setText(message);
        Log.i(TAG, message);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (web != null) {
            web.stopLoading();
            web.setWebViewClient(null);
            if (web.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) web.getParent()).removeView(web);
            }
            web.destroy();
        }
        super.onDestroy();
    }
}
