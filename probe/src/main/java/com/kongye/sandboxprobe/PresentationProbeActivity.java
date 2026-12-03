package com.kongye.sandboxprobe;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Synthetic backdrop; the excluded translucent child must not cover it with black. */
public final class PresentationProbeActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(50, 160, 50, 50);
        page.setBackgroundColor(0xFFD9EFCB);
        TextView text = new TextView(this);
        text.setText("透明窗口背景自检\n应始终看到这块浅绿色背景");
        text.setTextSize(24);
        text.setTextColor(0xFF193D2B);
        page.addView(text);
        Button open = new Button(this); open.setText("打开透明确认窗口");
        open.setOnClickListener(v -> startActivity(new Intent(this, TranslucentProbeActivity.class)
                .putExtra("originTask", getTaskId())));
        page.addView(open);
        setContentView(page);
        android.util.Log.i("KongyePresentationProbe", "BACKDROP task=" + getTaskId());
    }
}
