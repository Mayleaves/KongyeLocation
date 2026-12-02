package io.virtualapp.dev;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.os.Process;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Exports only a recent exited process belonging to this application's real UID. */
final class ExitTraceExporter {
    static String export(Context context, int pid) throws Exception {
        if (Build.VERSION.SDK_INT < 30 || pid <= 0) return "EXIT_TRACE_UNSUPPORTED";
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        for (ApplicationExitInfo info : manager.getHistoricalProcessExitReasons(context.getPackageName(), pid, 4)) {
            if (info.getPid() != pid || info.getPackageUid() != Process.myUid()
                    || Math.abs(System.currentTimeMillis() - info.getTimestamp()) > 2 * 60 * 60 * 1000L) continue;
            try (InputStream trace = info.getTraceInputStream()) {
                if (trace == null) return "EXIT_TRACE_NOT_AVAILABLE";
                File output = new File(context.getCacheDir(), "exit-trace-" + pid + ".txt");
                int lines = 0;
                boolean section = false;
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(trace, StandardCharsets.UTF_8));
                     OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(output), StandardCharsets.UTF_8)) {
                    String line;
                    int size = 0;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("----- pid ")) section = line.startsWith("----- pid " + pid + " ");
                        if (!section) continue;
                        writer.write(line);
                        writer.write('\n');
                        lines++;
                        size += line.length();
                        if (line.startsWith("----- end " + pid + " ") || size > 1024 * 1024) break;
                    }
                }
                if (lines == 0) {
                    output.delete();
                    return "EXIT_TRACE_NO_MATCHING_PROCESS";
                }
                return "EXIT_TRACE_READY: pid=" + pid + " lines=" + lines;
            }
        }
        return "EXIT_TRACE_NO_RECENT_OWN_PROCESS";
    }
}
