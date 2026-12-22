package io.virtualapp.delegate;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.*;

public final class GuestDirsCheck {
    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory(new File(args[0]).toPath(), "guest-").toFile();
        String name = "com.tencent.wework";
        GuestDirs first = GuestDirs.prepare(root, name);
        check(first != null && new File(first.files, "src_log/java/qqmail").isDirectory());
        check(first.cache.isDirectory() && GuestDirs.prepare(root, name).files.equals(first.files));
        for (String path : new String[]{"", ".", "..", "x/y", "../test", "a\\b"}) {
            check(GuestDirs.child(first.files, path) == null);
        }
        File other = new File(root, "user2");
        check(other.mkdir());
        GuestDirs second = GuestDirs.prepare(other, name);
        check(second != null && !second.files.equals(first.files));
        File conflict = new File(root, "blocked/files/src_log/java");
        check(conflict.mkdirs());
        File occupied = new File(conflict, "qqmail");
        check(occupied.createNewFile());
        check(GuestDirs.prepare(root, "blocked") == null && occupied.isFile());
        check(GuestDirs.prepare(other, "kongye-private-external") != null);
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            java.util.List<Future<GuestDirs>> concurrent = new java.util.ArrayList<>();
            for (int i = 0; i < 32; i++) concurrent.add(executor.submit(() -> GuestDirs.prepare(root, "race")));
            for (Future<GuestDirs> result : concurrent) check(result.get() != null);
        } finally {
            executor.shutdownNow();
        }
        System.out.println("PASS missing dirs, reuse, traversal, isolation, file conflict, backup path, parallel creation");
    }
}
