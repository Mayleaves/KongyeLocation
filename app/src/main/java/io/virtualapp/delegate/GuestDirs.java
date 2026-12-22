package io.virtualapp.delegate;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** Resolve only single directory components below the current guest's storage. */
final class GuestDirs {
    final File files;
    final File cache;

    private GuestDirs(File files, File cache) {
        this.files = files;
        this.cache = cache;
    }

    static GuestDirs prepare(File root, String name) {
        try {
            File guest = child(root.getCanonicalFile(), name);
            if (guest == null) return null;
            File files = child(guest, "files");
            File cache = child(guest, "cache");
            if (files == null || cache == null) return null;
            // The native logger aborts if this path cannot be created.
            File logs = child(files, "src_log");
            File javaLogs = child(logs, "java");
            return child(javaLogs, "qqmail") != null ? new GuestDirs(files, cache) : null;
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    static File child(File parent, String name) {
        if (parent == null || name == null || name.isEmpty() || name.contains("/")
                || name.contains("\\") || name.equals(".") || name.equals("..")
                || name.indexOf(0) >= 0) return null;
        File dir = new File(parent, name);
        try {
            if (Files.isSymbolicLink(dir.toPath()) || !dir.equals(dir.getCanonicalFile())) return null;
            // Other guest processes may have created this directory since the check.
            if (!dir.isDirectory()) dir.mkdir();
            return dir.isDirectory() && dir.canWrite() && dir.equals(dir.getCanonicalFile()) ? dir : null;
        } catch (IOException | SecurityException e) {
            return null;
        }
    }
}
