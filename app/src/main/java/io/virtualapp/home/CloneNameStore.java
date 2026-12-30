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
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Host-written names, atomically readable by guest processes without a preferences cache. */
public final class CloneNameStore {
    public static final int MAX_NAME_LENGTH = 40;
    private static final int MAX_FILE_BYTES = 1024 * 1024;
    private static final Object WRITE_LOCK = new Object();
    private static final Pattern PACKAGE_NAME = Pattern.compile("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*");
    private final File file;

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

    public static String displayName(Map<String, String> names, String packageName, int userId,
                                     String originalName) {
        return label(names, packageName, userId, originalName)
                + (userId > 0 ? " · 分身" + userId : "");
    }

    public Map<String, String> readAll() throws IOException {
        Properties properties = new Properties();
        try {
            // Do not probe with File.exists(): guest processes intercept access/faccessat.
            if (Files.size(file.toPath()) > MAX_FILE_BYTES) throw new IOException("名称文件过大");
            try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
        } catch (NoSuchFileException absent) {
            return Collections.emptyMap();
        } catch (IllegalArgumentException error) {
            throw new IOException("名称文件格式无效", error);
        }
        Map<String, String> names = new TreeMap<>();
        for (String key : properties.stringPropertyNames()) names.put(key, properties.getProperty(key));
        try {
            return Collections.unmodifiableMap(validateSnapshot(names));
        } catch (IllegalArgumentException error) {
            throw new IOException("名称文件格式无效", error);
        }
    }

    public void set(String packageName, int userId, String name) throws IOException {
        String key = key(packageName, userId);
        String value = normalizeName(name);
        synchronized (WRITE_LOCK) {
            Map<String, String> names = new TreeMap<>(readAll());
            names.put(key, value);
            write(names);
        }
    }

    public void remove(String packageName, int userId) throws IOException {
        String key = key(packageName, userId);
        synchronized (WRITE_LOCK) {
            Map<String, String> names = new TreeMap<>(readAll());
            if (names.remove(key) != null) write(names);
        }
    }

    /** Validate the entire archive before replacing anything. Older archives omit this section. */
    public void replaceAll(Map<String, String> names) throws IOException {
        Map<String, String> validated = validateSnapshot(names);
        synchronized (WRITE_LOCK) {
            write(validated);
        }
    }

    public static Map<String, String> validateSnapshot(Map<String, String> names) {
        Map<String, String> result = new TreeMap<>();
        for (Map.Entry<String, String> entry : names.entrySet()) {
            String rawKey = entry.getKey();
            int separator = rawKey == null ? -1 : rawKey.indexOf(':');
            if (separator <= 0) throw new IllegalArgumentException("无效的分身名称记录");
            int userId;
            try {
                userId = Integer.parseInt(rawKey.substring(0, separator));
            } catch (NumberFormatException error) {
                throw new IllegalArgumentException("无效的分身编号", error);
            }
            String canonical = key(rawKey.substring(separator + 1), userId);
            if (!canonical.equals(rawKey)) throw new IllegalArgumentException("无效的分身名称记录");
            result.put(canonical, normalizeName(entry.getValue()));
        }
        return result;
    }

    private void write(Map<String, String> names) throws IOException {
        Properties properties = new Properties();
        properties.putAll(names);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(bytes, StandardCharsets.UTF_8)) {
            properties.store(writer, "Kongye per-app per-user names");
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
