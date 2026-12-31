package io.virtualapp.home;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Standalone JVM regression checks: exercise the production store, with no Android mocks. */
public final class CloneNamesCheck {
    private static int assertions;

    public static void main(String[] args) throws Exception {
        File directory = Files.createTempDirectory("kongye-clone-names-").toFile();
        try {
            namesAndSpaces(directory);
            optionalNumbering(directory);
            validation(directory);
            restore(directory);
            concurrentSnapshots(directory);
            malformedAndOversizedFiles(directory);
            System.out.println("CloneNamesCheck: " + assertions + " assertions passed");
        } finally {
            delete(directory);
        }
    }

    private static void namesAndSpaces(File directory) throws Exception {
        File file = new File(directory, "names.properties");
        CloneNameStore store = new CloneNameStore(file);
        equal("微信", CloneNameStore.displayName(store.readAll(), "com.example.chat", 1, "微信"));
        store.set("com.example.chat", 1, "  工作微信  ");
        store.set("com.example.chat", 2, "生活微信");
        store.set("com.example.notes", 1, "工作笔记");
        Map<String, String> names = new CloneNameStore(file).readAll();
        equal("工作微信", CloneNameStore.label(names, "com.example.chat", 1, "微信"));
        equal("生活微信", CloneNameStore.label(names, "com.example.chat", 2, "微信"));
        equal("工作笔记", CloneNameStore.label(names, "com.example.notes", 1, "笔记"));
        equal("微信", CloneNameStore.label(names, "com.example.chat", 0, "微信"));
        equal("工作微信", CloneNameStore.displayName(names, "com.example.chat", 1, "微信"));
        store.set("com.example.chat", 1, "办公😀");
        equal("办公😀", new CloneNameStore(file).readAll().get(CloneNameStore.key("com.example.chat", 1)));
        store.remove("com.example.chat", 1);
        equal("微信", CloneNameStore.label(store.readAll(), "com.example.chat", 1, "微信"));
        equal("生活微信", store.readAll().get(CloneNameStore.key("com.example.chat", 2)));
        store.remove("com.example.chat", 1);
        equal(2, store.readAll().size());
        check(!CloneNameStore.shortcutId("com.example.app1", 2)
                .equals(CloneNameStore.shortcutId("com.example.app", 12)), "shortcut IDs collided");
        check(!CloneNameStore.shortcutId("com.example.chat", 1)
                .equals(CloneNameStore.shortcutId("com.example.chat", 2)), "clone IDs collided");
    }

    private static void optionalNumbering(File directory) throws Exception {
        File file = new File(directory, "numbering.properties");
        CloneNameStore store = new CloneNameStore(file);
        check(!store.readSnapshot().showsNumber("com.example.chat", 1), "Numbering was enabled by default");
        store.setDisplay("com.example.chat", 1, "工作微信", true);
        CloneNameStore.Snapshot snapshot = new CloneNameStore(file).readSnapshot();
        equal("工作微信 · 分身1", snapshot.displayName("com.example.chat", 1, "微信"));
        check(snapshot.showsNumber("com.example.chat", 1), "Explicit numbering was not persisted");
        check(!snapshot.showsNumber("com.example.chat", 2), "Numbering affected another clone");
        check(!snapshot.showsNumber("com.example.notes", 1), "Numbering affected another app");
        store.set("com.example.chat", 1, "办公微信");
        equal("办公微信 · 分身1", store.readSnapshot().displayName("com.example.chat", 1, "微信"));
        store.setDisplay("com.example.chat", 1, "办公微信", false);
        equal("办公微信", store.readSnapshot().displayName("com.example.chat", 1, "微信"));
        check(store.readSnapshot().numbered.isEmpty(), "Numbering could not be disabled");
        store.setDisplay("com.example.chat", 1, null, true);
        equal("微信 · 分身1", store.readSnapshot().displayName("com.example.chat", 1, "微信"));
        Map<String, String> names = new HashMap<>();
        names.put(CloneNameStore.key("com.example.chat", 1), "恢复名称");
        store.replaceAll(names);
        check(store.readSnapshot().showsNumber("com.example.chat", 1), "Older backup erased explicit numbering");
        store.replaceAll(names, java.util.Collections.emptySet());
        equal("恢复名称", store.readSnapshot().displayName("com.example.chat", 1, "微信"));
        invalid(() -> store.replaceAll(names, java.util.Collections.singleton("01:com.example.chat")));
        invalid(() -> store.replaceAll(names, java.util.Collections.singleton("0:com.example.chat")));
        equal("恢复名称", store.readSnapshot().displayName("com.example.chat", 1, "微信"));
        store.setDisplay("com.example.chat", 1, "工作微信", true);
        store.remove("com.example.chat", 1);
        check(store.readSnapshot().names.isEmpty() && store.readSnapshot().numbered.isEmpty(), "Removed clone kept display settings");
    }

    private static void validation(File directory) throws Exception {
        equal("工作", CloneNameStore.normalizeName("\u00a0\u3000工作\u3000\u00a0"));
        String limit = repeat("字", CloneNameStore.MAX_NAME_LENGTH);
        equal(limit, CloneNameStore.normalizeName(limit));
        invalid(() -> CloneNameStore.normalizeName(limit + "字"));
        for (String name : new String[]{"", "  ", "\u3000\u00a0", "a\nb", "a\tb", "a\u0000b", "a\u2028b", "a\uD800b"}) {
            invalid(() -> CloneNameStore.normalizeName(name));
        }
        invalid(() -> CloneNameStore.normalizeName(null));
        invalid(() -> CloneNameStore.key("../escape", 1));
        invalid(() -> CloneNameStore.key("com.example.app", -1));
        invalid(() -> CloneNameStore.key(null, 1));
        CloneNameStore store = new CloneNameStore(new File(directory, "validate.properties"));
        store.set("com.example.chat", 1, "原名");
        invalid(() -> store.set("com.example.chat", 1, " "));
        equal("原名", store.readAll().get(CloneNameStore.key("com.example.chat", 1)));
    }

    private static void restore(File directory) throws Exception {
        CloneNameStore store = new CloneNameStore(new File(directory, "restore.properties"));
        store.set("com.example.chat", 1, "旧名");
        Map<String, String> archive = new HashMap<>();
        archive.put(CloneNameStore.key("com.example.chat", 1), "工作微信");
        archive.put(CloneNameStore.key("com.example.chat", 2), "生活微信");
        store.replaceAll(archive);
        equal(archive, store.readAll());
        Map<String, String> bad = new HashMap<>(archive);
        bad.put("01:com.example.chat", "不应写入");
        invalid(() -> store.replaceAll(bad));
        equal(archive, store.readAll());
        bad.remove("01:com.example.chat");
        bad.put("-1:com.example.chat", "不应写入");
        invalid(() -> store.replaceAll(bad));
        equal(archive, store.readAll());
        bad.remove("-1:com.example.chat");
        bad.put("1:com.example.invalid", "a\nb");
        invalid(() -> store.replaceAll(bad));
        equal(archive, store.readAll());
        store.replaceAll(new HashMap<>());
        check(store.readAll().isEmpty(), "empty archive did not clear names");
    }

    private static void concurrentSnapshots(File directory) throws Exception {
        File file = new File(directory, "concurrent.properties");
        CloneNameStore store = new CloneNameStore(file);
        store.set("com.example.chat", 0, "默认");
        ExecutorService executor = Executors.newFixedThreadPool(5);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int user = 1; user <= 4; user++) {
                final int id = user;
                futures.add(executor.submit(() -> {
                    try {
                        for (int i = 0; i < 30; i++) new CloneNameStore(file).set("com.example.chat", id, "名称" + i);
                    } catch (IOException error) {
                        throw new RuntimeException(error);
                    }
                }));
            }
            futures.add(executor.submit(() -> {
                try {
                    for (int i = 0; i < 200; i++) CloneNameStore.validateSnapshot(new CloneNameStore(file).readAll());
                } catch (IOException error) {
                    throw new RuntimeException(error);
                }
            }));
            for (Future<?> future : futures) future.get(30, TimeUnit.SECONDS);
            equal(5, store.readAll().size());
            for (int user = 1; user <= 4; user++) {
                equal("名称29", store.readAll().get(CloneNameStore.key("com.example.chat", user)));
            }
            String[] leftovers = directory.list((dir, name) -> name.startsWith("clone-names-") && name.endsWith(".tmp"));
            equal(0, leftovers == null ? -1 : leftovers.length);
        } finally {
            executor.shutdownNow();
        }
    }

    private static void malformedAndOversizedFiles(File directory) throws Exception {
        File malformed = new File(directory, "malformed.properties");
        Files.write(malformed.toPath(), "1:com.example.chat=bad\\uXYZ0\n".getBytes(StandardCharsets.UTF_8));
        ioFailure(() -> new CloneNameStore(malformed).readAll());
        File oversized = new File(directory, "oversized.properties");
        Files.write(oversized.toPath(), new byte[1024 * 1024 + 1]);
        ioFailure(() -> new CloneNameStore(oversized).readAll());
    }

    private static String repeat(String value, int count) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < count; i++) result.append(value);
        return result.toString();
    }

    private static void equal(Object expected, Object actual) {
        check(expected.equals(actual), "expected " + expected + ", got " + actual);
    }

    private static void check(boolean passed, String message) {
        assertions++;
        if (!passed) throw new AssertionError(message);
    }

    private static void invalid(CheckedRunnable action) throws Exception {
        try {
            action.run();
            throw new AssertionError("invalid input was accepted");
        } catch (IllegalArgumentException expected) {
            assertions++;
        }
    }

    private static void ioFailure(CheckedRunnable action) throws Exception {
        try {
            action.run();
            throw new AssertionError("invalid file was accepted");
        } catch (IOException expected) {
            assertions++;
        }
    }

    private static void delete(File file) throws IOException {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        Files.deleteIfExists(file.toPath());
    }

    private interface CheckedRunnable {
        void run() throws Exception;
    }
}
