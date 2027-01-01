package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Safe native target for gesture QA: only a counter and its own result file, no network, location or accounts. */
public final class ClickerProbeActivity extends Activity {
    private int clicks;
    private TextView count;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFFF4F6FA);
        TextView title = new TextView(this);
        title.setText("连点器输入自检");
        title.setTextSize(18);
        title.setTextColor(0xFF181A20);
        FrameLayout.LayoutParams heading = new FrameLayout.LayoutParams(-1, dp(56), Gravity.TOP);
        title.setGravity(Gravity.CENTER);
        root.addView(title, heading);
        count = new TextView(this);
        count.setTextSize(16);
        count.setTextColor(Color.WHITE);
        count.setGravity(Gravity.CENTER);
        count.setContentDescription("自检计数按钮");
        count.setBackgroundColor(0xFF426DB4);
        count.setOnClickListener(view -> { clicks++; update(); });
        FrameLayout.LayoutParams target = new FrameLayout.LayoutParams(dp(112), dp(72), Gravity.TOP | Gravity.LEFT);
        target.leftMargin = dp(8);
        target.topMargin = dp(128);
        root.addView(count, target);
        android.widget.EditText editor = new android.widget.EditText(this);
        editor.setTextSize(14);
        editor.setSingleLine(true);
        editor.setHint("点此显示键盘，验证悬浮入口");
        editor.setContentDescription("键盘自检输入");
        FrameLayout.LayoutParams editing = new FrameLayout.LayoutParams(-1, dp(48), Gravity.TOP);
        editing.setMargins(dp(16), dp(230), dp(16), 0);
        root.addView(editor, editing);
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        TextView help = new TextView(this);
        help.setText("仅测试输入次数。离开此页后连点器必须暂停。\n可重复打开此页检查悬浮入口，不会自动开始点击。");
        help.setTextSize(13);
        help.setTextColor(0xFF656B79);
        FrameLayout.LayoutParams notes = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        notes.setMargins(dp(16), 0, dp(16), dp(40));
        root.addView(help, notes);
        clicks = state == null ? 0 : state.getInt("clicks", 0);
        update();
        setContentView(root);
    }

    /** A singleTop re-open is deliberately not a new window-state event. */
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); }
    @Override protected void onSaveInstanceState(Bundle state) { state.putInt("clicks", clicks); super.onSaveInstanceState(state); }
    private void update() {
        count.setText("输入次数 " + clicks);
        java.io.File directory = getExternalFilesDir("clicker_counter");
        if (directory != null) {
            if (!directory.isDirectory()) directory.mkdirs();
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(new java.io.File(directory, "state.json"))) {
                String value = "{\"count\":" + clicks + ",\"pid\":" + android.os.Process.myPid() + "}";
                output.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException ignored) { }
        }
    }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
