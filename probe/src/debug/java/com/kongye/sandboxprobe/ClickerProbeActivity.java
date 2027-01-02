package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Safe native target for gesture QA: fixed A/B buttons and order log, no network, location or accounts. */
public final class ClickerProbeActivity extends Activity {
    private int clicksA;
    private int clicksB;
    private int controlClicks;
    private long lastClickMs;
    private final StringBuilder order = new StringBuilder();
    private final StringBuilder times = new StringBuilder();
    private TextView buttonA;
    private TextView buttonB;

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
        buttonA = fixedButton(root, 128, 8, 0xFF426DB4, "自检按钮A", () -> {
            clicksA++;
            record("A");
        });
        buttonB = fixedButton(root, 128, 168, 0xFF2F7D6D, "自检按钮B", () -> {
            clicksB++;
            record("B");
        });
        android.widget.EditText editor = new android.widget.EditText(this);
        editor.setTextSize(14);
        editor.setSingleLine(true);
        editor.setHint("点此显示键盘，验证悬浮入口");
        editor.setContentDescription("键盘自检输入");
        FrameLayout.LayoutParams editing = new FrameLayout.LayoutParams(-1, dp(48), Gravity.TOP);
        editing.setMargins(dp(16), dp(230), dp(16), 0);
        root.addView(editor, editing);
        TextView other = new TextView(this);
        other.setTextSize(14);
        other.setText("其他控件");
        other.setTextColor(0xFF181A20);
        other.setGravity(Gravity.CENTER);
        other.setBackgroundColor(0xFFE3E8F2);
        other.setContentDescription("其他控件");
        other.setOnClickListener(view -> {
            controlClicks++;
            update();
            // Emit a real same-package, non-Activity WINDOW_STATE_CHANGED control event.
            view.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        });
        FrameLayout.LayoutParams otherLayout = new FrameLayout.LayoutParams(dp(128), dp(48), Gravity.TOP | Gravity.LEFT);
        otherLayout.leftMargin = dp(176);
        otherLayout.topMargin = dp(300);
        root.addView(other, otherLayout);
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        TextView help = new TextView(this);
        help.setText("仅测试编号点击顺序与次数。离开此页后连点器必须暂停。\n可重复打开此页检查悬浮入口，不会自动开始点击。");
        help.setTextSize(13);
        help.setTextColor(0xFF656B79);
        FrameLayout.LayoutParams notes = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        notes.setMargins(dp(16), 0, dp(16), dp(24));
        root.addView(help, notes);
        if (state != null) {
            clicksA = state.getInt("clicksA", 0);
            clicksB = state.getInt("clicksB", 0);
            controlClicks = state.getInt("controlClicks", 0);
            lastClickMs = state.getLong("lastClickMs", 0);
            String savedOrder = state.getString("order", "");
            if (savedOrder != null) order.append(savedOrder);
            String savedTimes = state.getString("times", "");
            if (savedTimes != null) times.append(savedTimes);
        }
        update();
        setContentView(root);
    }

    private TextView fixedButton(FrameLayout root, int topMargin, int leftMargin, int color,
                                 String description, Runnable action) {
        TextView button = new TextView(this);
        button.setTextSize(15);
        button.setTextColor(Color.WHITE);
        button.setGravity(Gravity.CENTER);
        button.setContentDescription(description);
        button.setBackgroundColor(color);
        button.setOnClickListener(view -> action.run());
        FrameLayout.LayoutParams target = new FrameLayout.LayoutParams(dp(112), dp(72), Gravity.TOP | Gravity.LEFT);
        target.leftMargin = dp(leftMargin);
        target.topMargin = dp(topMargin);
        root.addView(button, target);
        return button;
    }

    private void record(String id) {
        lastClickMs = android.os.SystemClock.uptimeMillis();
        if (order.length() > 0) { order.append(','); times.append(','); }
        order.append('"').append(id).append('"');
        times.append(lastClickMs);
        update();
    }

    /** A singleTop re-open is deliberately not a new window-state event. */
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("clicksA", clicksA);
        state.putInt("clicksB", clicksB);
        state.putInt("controlClicks", controlClicks);
        state.putLong("lastClickMs", lastClickMs);
        state.putString("order", order.toString());
        state.putString("times", times.toString());
        super.onSaveInstanceState(state);
    }
    private void update() {
        int clicks = clicksA + clicksB;
        buttonA.setText("A 按钮 · " + clicksA);
        buttonB.setText("B 按钮 · " + clicksB);
        java.io.File directory = getExternalFilesDir("clicker_counter");
        if (directory != null) {
            if (!directory.isDirectory()) directory.mkdirs();
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(new java.io.File(directory, "state.json"))) {
                String value = "{\"count\":" + clicks + ",\"a\":" + clicksA + ",\"b\":" + clicksB
                        + ",\"control\":" + controlClicks
                        + ",\"pid\":" + android.os.Process.myPid() + ",\"order\":[" + order + "]"
                        + ",\"times\":[" + times + "],\"lastTimeMs\":" + lastClickMs + "}";
                output.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException ignored) { }
        }
    }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
