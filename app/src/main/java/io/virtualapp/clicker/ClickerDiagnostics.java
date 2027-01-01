package io.virtualapp.clicker;

import android.content.Context;
import android.os.SystemClock;

/** Bounded host-private status history; never reads target texts, screenshots or account data. */
final class ClickerDiagnostics {
    private static final String PREFS = "kongye_clicker_diagnostics";
    private static String last = "";
    private ClickerDiagnostics() { }
    static synchronized void record(Context context, String event) {
        if (event == null || event.equals(last)) return;
        last = event;
        try {
            android.content.SharedPreferences store = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String history = store.getString("events", "");
            if (history == null) history = "";
            String line = SystemClock.uptimeMillis() + " " + event.replace('\n', ' ');
            if (line.length() > 200) line = line.substring(0, 200);
            history = history + line + "\n";
            String[] lines = history.split("\n");
            StringBuilder kept = new StringBuilder();
            for (int i = Math.max(0, lines.length - 24); i < lines.length; i++) kept.append(lines[i]).append('\n');
            store.edit().putString("events", kept.toString()).apply();
        } catch (RuntimeException unavailable) { }
    }
    static String history(Context context) {
        try { return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("events", ""); }
        catch (RuntimeException unavailable) { return "诊断记录暂不可用"; }
    }
}
