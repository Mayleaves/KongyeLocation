package com.lody.virtual.client.stub;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Each outgoing grant names one immutable copy, even when display names coincide. */
final class SharedFileCache {
    private static final String PENDING = ".copying";
    private static final long BACKGROUND_BYTES = 1024L * 1024;
    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(0, 2, 30,
            TimeUnit.SECONDS, new ArrayBlockingQueue<>(2), runnable -> {
                Thread thread = new Thread(runnable, "SharedFileCopy");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.CallerRunsPolicy());
    private static long lastPrune;

    private SharedFileCache() {}

    static String safeName(String raw) {
        String name = raw.replaceAll("[\\\\/\\p{Cntrl}:*?\"<>|]", "_").trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..") || name.equals(PENDING)) return "file";
        // Leave room for a MIME-derived extension and avoid splitting a Unicode character.
        if (name.getBytes(StandardCharsets.UTF_8).length <= 230) return name;
        int dot = name.lastIndexOf('.');
        String ext = dot > 0 && name.length() - dot <= 16 ? name.substring(dot) : "";
        String stem = name.substring(0, name.length() - ext.length());
        if (stem.codePointCount(0, stem.length()) > 230)
            stem = stem.substring(0, stem.offsetByCodePoints(0, 230));
        while ((stem + ext).getBytes(StandardCharsets.UTF_8).length > 230)
            stem = stem.substring(0, stem.offsetByCodePoints(stem.length(), -1));
        return stem + ext;
    }

    // Takes ownership of source, including on preparation or scheduling failure.
    static File stage(File root, String name, InputStream source, long size) throws IOException {
        File dir = new File(root, UUID.randomUUID().toString().replace("-", ""));
        File target = new File(dir, safeName(name));
        File pending = new File(dir, PENDING);
        boolean created = false, handedOff = false;
        try {
            if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory()) throw new IOException("No cache");
            prune(root);
            created = dir.mkdir();
            if (!created || !pending.createNewFile()) throw new IOException("No staging file");
            if (size >= BACKGROUND_BYTES) {
                WORKERS.execute(() -> {
                    try {
                        publish(source, pending, target, size);
                    } catch (IOException | RuntimeException error) {
                        // Absence of both paths tells the reader the transfer failed.
                        System.err.println("Shared file copy failed: " + error.getClass().getSimpleName());
                    }
                });
                handedOff = true;
            } else {
                handedOff = true;
                publish(source, pending, target, size);
            }
            return target;
        } finally {
            if (!handedOff) {
                if (created) { pending.delete(); dir.delete(); }
                source.close();
            }
        }
    }

    private static void publish(InputStream source, File pending, File target, long size) throws IOException {
        boolean complete = false;
        try {
            try (InputStream in = source; FileOutputStream out = new FileOutputStream(pending)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            }
            if (size >= 0 && pending.length() != size) throw new IOException("Incomplete copy");
            if (!pending.renameTo(target)) throw new IOException("Cannot publish");
            complete = true;
        } finally {
            if (!complete) {
                pending.delete();
                target.getParentFile().delete();
            }
        }
    }

    static File resolve(File root, List<String> parts, boolean open) throws FileNotFoundException {
        // The in-app updater still issues single-segment links for its own APKs.
        if (parts.size() != 1 && parts.size() != 2) throw new FileNotFoundException("Invalid link");
        String name = parts.get(parts.size() - 1);
        if (name.isEmpty() || name.equals(".") || name.equals("..") || name.equals(PENDING)
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0)
            throw new FileNotFoundException("Invalid name");
        File dir = root;
        if (parts.size() == 2) {
            String token = parts.get(0);
            if (!token.matches("[0-9a-f]{32}")) throw new FileNotFoundException("Invalid token");
            dir = new File(root, token);
            if (!Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS))
                throw new FileNotFoundException("Expired link");
        }
        File file = new File(dir, name);
        if (parts.size() == 2) {
            File pending = new File(dir, PENDING);
            // Guest and provider live in different processes. Only the reader waits for
            // the atomic rename. Metadata queries can immediately return an unknown size.
            long start = System.nanoTime();
            while (pending.exists()) {
                if (!open) return file;
                if (System.nanoTime() - start > TimeUnit.SECONDS.toNanos(30))
                    throw new FileNotFoundException("Copy timeout");
                try { Thread.sleep(25); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new FileNotFoundException("Read cancelled");
                }
            }
        }
        if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new FileNotFoundException("File unavailable");
        return file;
    }

    private static synchronized void prune(File root) {
        long now = System.currentTimeMillis();
        if (now - lastPrune < TimeUnit.HOURS.toMillis(1)) return;
        lastPrune = now;
        File[] dirs = root.listFiles();
        if (dirs == null) return;
        for (File dir : dirs) {
            if (!dir.getName().matches("[0-9a-f]{32}") || !Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS)
                    || now - dir.lastModified() < TimeUnit.HOURS.toMillis(12)) continue;
            File[] children = dir.listFiles();
            if (children != null) for (File child : children) child.delete();
            dir.delete();
        }
    }
}
