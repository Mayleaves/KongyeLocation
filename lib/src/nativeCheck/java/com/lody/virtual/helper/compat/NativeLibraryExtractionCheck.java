package com.lody.virtual.helper.compat;

import com.lody.virtual.helper.utils.VLog;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

/** Standalone JVM regression runner; all fixture files stay under the supplied build directory. */
public final class NativeLibraryExtractionCheck {
    static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    static File archive(File root, String name, String... entries) throws IOException {
        File apk = new File(root, name);
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(apk))) {
            for (int i=0; i<entries.length; i+=2) {
                out.putNextEntry(new ZipEntry(entries[i])); out.write(entries[i+1].getBytes("UTF-8")); out.closeEntry();
            }
        }
        return apk;
    }
    public static void main(String[] args) throws Exception {
        // This runner has its own JVM. Android's logcat is not available on the host.
        VLog.OPEN_LOG = false;
        Path fixtures = Files.createDirectories(Paths.get(args[0]));
        File root = Files.createTempDirectory(fixtures, "run-").toFile();
        File libs = new File(root, "libs");
        File apk = archive(root,"mixed.apk", "lib/armeabi-v7a/libprobe.so","32bit", "lib/arm64-v8a/libprobe.so","64bit");
        String[] arm64 = {"arm64-v8a"};
        require(NativeLibraryHelperCompat.extractForProcess(apk,libs,arm64)==1, "initial extraction");
        File target = new File(libs,"libprobe.so");
        require(new String(Files.readAllBytes(target.toPath()),"UTF-8").equals("64bit"), "correct process ABI");
        Files.write(target.toPath(), "WRONG".getBytes("UTF-8"));
        NativeLibraryHelperCompat.extractForProcess(apk,libs,arm64);
        require(new String(Files.readAllBytes(target.toPath()),"UTF-8").equals("64bit"), "same-size damaged library repair");
        long stamp = target.lastModified();
        NativeLibraryHelperCompat.extractForProcess(apk,libs,arm64);
        require(target.lastModified()==stamp, "valid file should not be replaced");
        require(target.delete(), "delete fixture library");
        NativeLibraryHelperCompat.extractForProcess(apk,libs,arm64);
        require(target.length()==5, "missing library repair");
        File only32 = archive(root,"only32.apk","lib/armeabi-v7a/libwrong.so","32");
        require(NativeLibraryHelperCompat.extractForProcess(only32,libs,arm64)==-1,"reject wrong architecture");
        require(!new File(libs,"libwrong.so").exists(), "no wrong-ABI writes");
        File empty = archive(root,"resource-split.apk","res/raw/config","no native libraries");
        require(NativeLibraryHelperCompat.extractForProcess(empty,libs,arm64)==0,"resource-only split");
        File split = archive(root,"arm64-split.apk","lib/arm64-v8a/libsplit.so","split");
        NativeLibraryHelperCompat.extractForProcess(split,libs,arm64);
        require(target.isFile() && new File(libs,"libsplit.so").isFile(),"split extraction preserves base libraries");
        File traversal = archive(root,"traversal.apk","lib/arm64-v8a/../escape.so","bad");
        boolean rejected = false;
        try { rejected = NativeLibraryHelperCompat.extractForProcess(traversal,libs,arm64)==0; } catch (IOException expected) { rejected=true; }
        require(rejected && !new File(root,"escape.so").exists(),"reject path traversal");
        System.out.println("PASS: process ABI, missing/corrupt repair, unchanged files, resource/split APKs, path traversal");
    }
}
