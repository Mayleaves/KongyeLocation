package com.lody.virtual.client.stub;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Standalone JVM regression test. Run main with an existing build directory as argument. */
public final class SharedFileCacheCheck {
    private static void check(boolean ok, String text) {
        if (!ok) throw new AssertionError(text);
    }

    private static List<String> link(File f) {
        return Arrays.asList(f.getParentFile().getName(), f.getName());
    }

    private static void reject(File root, String... parts) throws Exception {
        try {
            SharedFileCache.resolve(root, Arrays.asList(parts), true);
            throw new AssertionError("accepted invalid link");
        } catch (FileNotFoundException expected) { }
    }

    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory(new File(args[0]).toPath(), "share-check-").toFile();
        String name = "报告..2026.ZIP";
        byte[] first = {1, 2, 3}, second = {4, 5};
        File a = SharedFileCache.stage(root, name, new ByteArrayInputStream(first), -1);
        File b = SharedFileCache.stage(root, name, new ByteArrayInputStream(second), second.length);
        check(!a.equals(b) && name.equals(a.getName()) && name.equals(b.getName()), "duplicate name");
        check(Arrays.equals(first, Files.readAllBytes(SharedFileCache.resolve(root, link(a), true).toPath())), "overwritten");
        check(Arrays.equals(second, Files.readAllBytes(SharedFileCache.resolve(root, link(b), true).toPath())), "second copy");
        File apk = new File(root, "v1.apk");
        Files.write(apk.toPath(), first);
        check(apk.equals(SharedFileCache.resolve(root, Arrays.asList("v1.apk"), true)), "legacy link");
        reject(root, "..");
        reject(root, "a/b");
        reject(root, "..", "v1.apk");
        reject(root, a.getParentFile().getName(), ".copying");
        reject(root, a.getParentFile().getName(), "../v1.apk");
        String longName = SharedFileCache.safeName(String.join("", java.util.Collections.nCopies(100, "中文📦")) + ".zip");
        check(longName.endsWith(".zip") && longName.getBytes(StandardCharsets.UTF_8).length <= 230, "safe extension");
        check(longName.equals(new String(longName.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)), "unicode split");
        int before = root.list().length;
        try {
            SharedFileCache.stage(root, name, new ByteArrayInputStream(first), 5);
            throw new AssertionError("truncation not detected");
        } catch (IOException expected) { }
        boolean[] closed = {false};
        try {
            SharedFileCache.stage(root, name, new InputStream() {
                public int read() throws IOException { throw new IOException("stream error"); }
                public void close() { closed[0] = true; }
            }, -1);
            throw new AssertionError("stream error ignored");
        } catch (IOException expected) { }
        check(closed[0] && root.list().length == before, "failed copy leaked");
        byte[] large = new byte[1024 * 1024];
        large[large.length - 1] = 1;
        CountDownLatch gate = new CountDownLatch(1);
        File pending = SharedFileCache.stage(root, name, new ByteArrayInputStream(large) {
            @Override public synchronized int read(byte[] data, int off, int len) {
                try {
                    if (!gate.await(3, TimeUnit.SECONDS)) throw new AssertionError("blocked caller");
                } catch (InterruptedException ex) { throw new AssertionError(ex); }
                return super.read(data, off, len);
            }
        }, large.length);
        check(!pending.exists() && pending.equals(SharedFileCache.resolve(root, link(pending), false)), "partial exposure");
        gate.countDown();
        File ready = SharedFileCache.resolve(root, link(pending), true);
        check(Arrays.equals(large, Files.readAllBytes(ready.toPath())), "async copy");
        for (File f : new File[]{a, b, ready}) {
            Files.delete(f.toPath());
            Files.delete(f.getParentFile().toPath());
        }
        Files.delete(apk.toPath());
        Files.delete(root.toPath());
        System.out.println("SharedFileCacheCheck passed");
    }
}
