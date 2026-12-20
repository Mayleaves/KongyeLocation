package com.lody.virtual.helper.utils;

import com.lody.virtual.os.VEnvironment;
import org.json.JSONObject;
import java.io.*;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** Explicitly enabled, local-only bounded diagnostics shared by host and guest processes. */
public final class LocationDiagnosticLog {
    private static final Object LOCAL_LOCK = new Object();
    private static final long MAX_BYTES = 1024 * 1024;
    private static final ExecutorService WRITER = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128), runnable -> {
                Thread thread = new Thread(runnable, "KongyeLocationDiagnostics");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.DiscardPolicy());

    private LocationDiagnosticLog() { }
    private static File directory() { return new File(VEnvironment.getSystemSecureDirectory(), "location-diagnostics"); }
    private static File file(String name) { return new File(directory(), name); }

    public static long enabledUntil() {
        try (DataInputStream input = new DataInputStream(new FileInputStream(file("enabled")))) {
            return input.readLong();
        } catch (IOException | RuntimeException ignored) { return 0; }
    }
    public static boolean isEnabled() { return enabledUntil() > System.currentTimeMillis(); }
    private static long generation() {
        try (DataInputStream input = new DataInputStream(new FileInputStream(file("enabled")))) {
            input.readLong();
            return input.readLong();
        } catch (IOException | RuntimeException ignored) { return 0; }
    }

    public static void setEnabled(boolean enabled) throws IOException {
        synchronized (LOCAL_LOCK) {
            if (!directory().isDirectory() && !directory().mkdirs()) throw new IOException("Cannot create diagnostic directory");
            try (RandomAccessFile lockFile = new RandomAccessFile(file("lock"), "rw");
                 FileLock lock = lockFile.getChannel().lock()) {
                long nextGeneration = generation() + 1;
                try (DataOutputStream output = new DataOutputStream(new FileOutputStream(file("enabled")))) {
                    output.writeLong(enabled ? System.currentTimeMillis() + TimeUnit.HOURS.toMillis(24) : 0);
                    output.writeLong(nextGeneration);
                }
            }
        }
    }

    /** Each event is copied before enqueueing; diagnostics must never affect an SDK callback. */
    public static void record(JSONObject event) {
        long session = generation();
        if (!isEnabled() || session == 0) return;
        try {
            JSONObject copy = new JSONObject(event.toString());
            copy.put("timeMillis", System.currentTimeMillis());
            copy.put("elapsedMillis", android.os.SystemClock.elapsedRealtime());
            copy.put("pid", android.os.Process.myPid());
            String line = copy.toString() + "\n";
            WRITER.execute(() -> {
                synchronized (LOCAL_LOCK) {
                    if (!isEnabled() || generation() != session) return;
                    try (RandomAccessFile lockFile = new RandomAccessFile(file("lock"), "rw");
                         FileLock lock = lockFile.getChannel().lock()) {
                        if (!isEnabled() || generation() != session) return;
                        File current = file("events.jsonl");
                        if (current.length() >= MAX_BYTES) {
                            File previous = file("events.previous.jsonl");
                            if (previous.exists() && !previous.delete()) return;
                            if (!current.renameTo(previous)) return;
                        }
                        try (OutputStream output = new FileOutputStream(current, true)) {
                            output.write(line.getBytes(StandardCharsets.UTF_8));
                        }
                    } catch (IOException | RuntimeException ignored) { }
                }
            });
        } catch (Exception ignored) { }
    }

    public static void exportTo(OutputStream output, String header) throws IOException {
        synchronized (LOCAL_LOCK) {
            if (!directory().isDirectory() && !directory().mkdirs()) throw new IOException("Cannot create diagnostic directory");
            try (RandomAccessFile lockFile = new RandomAccessFile(file("lock"), "rw");
                 FileLock lock = lockFile.getChannel().lock()) {
                output.write(header.getBytes(StandardCharsets.UTF_8));
                for (String name : new String[]{"events.previous.jsonl", "events.jsonl"}) {
                    File source = file(name);
                    if (!source.isFile()) continue;
                    try (InputStream input = new FileInputStream(source)) {
                        byte[] buffer = new byte[8192];
                        int count;
                        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    }
                }
            }
        }
    }

    /** Stops recording first so queued or guest writes cannot recreate cleared content. */
    public static void clear() throws IOException {
        setEnabled(false);
        synchronized (LOCAL_LOCK) {
            try (RandomAccessFile lockFile = new RandomAccessFile(file("lock"), "rw");
                 FileLock lock = lockFile.getChannel().lock()) {
                for (String name : new String[]{"events.previous.jsonl", "events.jsonl"}) {
                    File target = file(name);
                    if (target.exists() && !target.delete()) throw new IOException("Cannot clear diagnostic log");
                }
            }
        }
    }
}
