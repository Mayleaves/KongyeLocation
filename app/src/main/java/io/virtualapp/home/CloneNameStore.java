package io.virtualapp.home;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Host-written display preferences, atomically readable without a cross-process preferences cache. */
public final class CloneNameStore {
    public static final int MAX_NAME_LENGTH = 40;
    private static final int MAX_FILE_BYTES = 1024 * 1024;
    private static final String NUMBER_PREFIX = "show-number:";
    private static final Object WRITE_LOCK = new Object();
    private static final Pattern PACKAGE_NAME = Pattern.compile("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*");
    private final File file;

    public static final class Snapshot {
        public final Map<String, String> names;
        public final Set<String> numbered;

        public Snapshot(Map<String, String> names, Set<String> numbered) {
            this.names = Collections.unmodifiableMap(validateSnapshot(names));
            this.numbered = Collections.unmodifiableSet(validateNumbered(numbered));
        }

        public boolean showsNumber(String packageName, int userId) {
            return userId > 0 && numbered.contains(key(packageName, userId));
        }

        public String displayName(String packageName, int userId, String originalName) {
            return CloneNameStore.displayName(names, packageName, userId, originalName,
                    showsNumber(packageName, userId));
        }
    }

    public CloneNameStore(File file) {
        this.file = file;
    }

    public static String key(String packageName, int userId) {
        if (userId < 0 || packageName == null || packageName.length() > 255
                || !PACKAGE_NAME.matcher(packageName).matches()) {
            throw new IllegalArgumentException("无效的应用分身");
        }
        return userId + ":" + packageName;
    }

    public static String shortcutId(String packageName, int userId) {
        return "kongye.clone:" + key(packageName, userId);
    }

    public static String normalizeName(String name) {
        if (name == null) throw new IllegalArgumentException("请输入名称");
        int start = 0;
        int end = name.length();
        while (start < end && isSpace(name.codePointAt(start))) {
            start += Character.charCount(name.codePointAt(start));
        }
        while (end > start && isSpace(name.codePointBefore(end))) {
            end -= Character.charCount(name.codePointBefore(end));
        }
        String value = name.substring(start, end);
        if (value.isEmpty()) throw new IllegalArgumentException("请输入名称");
        if (value.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("名称最多 " + MAX_NAME_LENGTH + " 个字");
        }
        for (int i = 0; i < value.length();) {
            int cp = value.codePointAt(i);
            int type = Character.getType(cp);
            if (Character.isISOControl(cp) || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR || type == Character.SURROGATE) {
                throw new IllegalArgumentException("名称不能包含换行或控制字符");
            }
            i += Character.charCount(cp);
        }
        return value;
    }

    private static boolean isSpace(int cp) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
    }

    public static String label(Map<String, String> names, String packageName, int userId,
                               String originalName) {
        String alias = names.get(key(packageName, userId));
        return alias != null ? alias : originalName;
    }

    /** Numbering is opt-in, including names imported from older versions. */
    public static String displayName(Map<String, String> names, String packageName, int userId,
                                     String originalName) {
        return displayName(names, packageName, userId, originalName, false);
    }

    public static String displayName(Map<String, String> names, String packageName, int userId,
                                     String originalName, boolean showNumber) {
        return label(names, packageName, userId, originalName)
                + (showNumber && userId > 0 ? " · 分身" + userId : "");
    }

    public Map<String, String> readAll() throws IOException {
        return readSnapshot().names;
    }

    public Snapshot readSnapshot() throws IOException {
        Properties properties = new Properties();
        try {
            // Guest processes intercept access/faccessat; do not probe with File.exists().
            if (Files.size(file.toPath()) > MAX_FILE_BYTES) throw new IOException("名称文件过大");
            try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
        } catch (NoSuchFileException absent) {
            return new Snapshot(Collections.emptyMap(), Collections.emptySet());
        } catch (IllegalArgumentException error) {
            throw new IOException("名称文件格式无效", error);
        }
        Map<String, String> names = new TreeMap<>();
        Set<String> numbered = new HashSet<>();
        try {
            for (String key : properties.stringPropertyNames()) {
                String value = properties.getProperty(key);
                if (key.startsWith(NUMBER_PREFIX)) {
                    if (!"true".equals(value)) throw new IllegalArgumentException("无效的编号显示设置");
                    numbered.add(key.substring(NUMBER_PREFIX.length()));
                } else {
                    names.put(key, value);
                }
            }
            return new Snapshot(names, numbered);
        } catch (IllegalArgumentException error) {
            throw new IOException("名称文件格式无效", error);
        }
    }

    public void set(String packageName, int userId, String name) throws IOException {
        String key = key(packageName, userId);
        String value = normalizeName(name);
        synchronized (WRITE_LOCK) {
            Snapshot current = readSnapshot();
            Map<String, String> names = new TreeMap<>(current.names);
            names.put(key, value);
            write(new Snapshot(names, current.numbered));
        }
    }

    /** A null name restores the original label while preserving the chosen numbering state. */
    public void setDisplay(String packageName, int userId, String name, boolean showNumber) throws IOException {
        String key = key(packageName, userId);
        String value = name == null ? null : normalizeName(name);
        synchronized (WRITE_LOCK) {
            Snapshot current = readSnapshot();
            Map<String, String> names = new TreeMap<>(current.names);
            Set<String> numbered = new HashSet<>(current.numbered);
            if (value == null) names.remove(key); else names.put(key, value);
            if (showNumber && userId > 0) numbered.add(key); else numbered.remove(key);
            write(new Snapshot(names, numbered));
        }
    }

    /** Used when removing a clone: clear both its name and its explicit numbering choice. */
    public void remove(String packageName, int userId) throws IOException {
        String key = key(packageName, userId);
        synchronized (WRITE_LOCK) {
            Snapshot current = readSnapshot();
            Map<String, String> names = new TreeMap<>(current.names);
            Set<String> numbered = new HashSet<>(current.numbered);
            boolean changed = names.remove(key) != null;
            changed |= numbered.remove(key);
            if (changed) write(new Snapshot(names, numbered));
        }
    }

    public void replaceAll(Map<String, String> names) throws IOException {
        replaceAll(names, null);
    }

    /** Missing numbering in an older archive preserves the current explicit choices. */
    public void replaceAll(Map<String, String> names, Set<String> numbered) throws IOException {
        Map<String, String> validatedNames = validateSnapshot(names);
        Set<String> validatedNumbers = numbered == null ? null : validateNumbered(numbered);
        synchronized (WRITE_LOCK) {
            write(new Snapshot(validatedNames,
                    validatedNumbers != null ? validatedNumbers : readSnapshot().numbered));
        }
    }

    public static Map<String, String> validateSnapshot(Map<String, String> names) {
        Map<String, String> result = new TreeMap<>();
        for (Map.Entry<String, String> entry : names.entrySet()) {
            validateKey(entry.getKey());
            result.put(entry.getKey(), normalizeName(entry.getValue()));
        }
        return result;
    }

    public static Set<String> validateNumbered(Set<String> numbered) {
        Set<String> result = new HashSet<>();
        for (String key : numbered) {
            int userId = validateKey(key);
            if (userId == 0) throw new IllegalArgumentException("默认空间不显示分身编号");
            result.add(key);
        }
        return result;
    }

    private static int validateKey(String rawKey) {
        int separator = rawKey == null ? -1 : rawKey.indexOf(':');
        if (separator <= 0) throw new IllegalArgumentException("无效的分身名称记录");
        int userId;
        try {
            userId = Integer.parseInt(rawKey.substring(0, separator));
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("无效的分身编号", error);
        }
        if (!key(rawKey.substring(separator + 1), userId).equals(rawKey)) {
            throw new IllegalArgumentException("无效的分身名称记录");
        }
        return userId;
    }

    private void write(Snapshot snapshot) throws IOException {
        Properties properties = new Properties();
        properties.putAll(snapshot.names);
        for (String key : snapshot.numbered) properties.put(NUMBER_PREFIX + key, "true");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(bytes, StandardCharsets.UTF_8)) {
            properties.store(writer, "Kongye per-app per-user display preferences");
        }
        if (bytes.size() > MAX_FILE_BYTES) throw new IOException("名称文件过大");
        Path directory = file.getAbsoluteFile().getParentFile().toPath();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, "clone-names-", ".tmp");
        try {
            try (FileOutputStream output = new FileOutputStream(temporary.toFile())) {
                bytes.writeTo(output);
                output.getFD().sync();
            }
            Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
