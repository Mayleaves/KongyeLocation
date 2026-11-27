package com.lody.virtual.helper.compat;

import android.annotation.TargetApi;
import android.os.Build;
import android.os.SystemClock;

import com.lody.virtual.helper.utils.Reflect;
import com.lody.virtual.helper.utils.VLog;

import java.io.File;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import mirror.com.android.internal.content.NativeLibraryHelper;
import mirror.dalvik.system.VMRuntime;

public class NativeLibraryHelperCompat {

	private static String TAG = NativeLibraryHelperCompat.class.getSimpleName();

	public static int copyNativeBinaries(File apkFile, File sharedLibraryDir) {
		if (Build.VERSION.SDK_INT >= 23) {
			try {
				return extractForProcess(apkFile, sharedLibraryDir,
						android.os.Process.is64Bit() ? Build.SUPPORTED_64_BIT_ABIS : Build.SUPPORTED_32_BIT_ABIS);
			} catch (Exception error) {
				VLog.e(TAG, "Native library extraction failed for " + apkFile.getName(), error);
				return -1;
			}
		}
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
			return copyNativeBinariesAfterL(apkFile, sharedLibraryDir);
		} else {
			return copyNativeBinariesBeforeL(apkFile, sharedLibraryDir);
		}
	}

	/** Uses the APK's bytes rather than hidden APIs whose extractNativeLibs behavior varies by OS. */
	static int extractForProcess(File apkFile, File sharedLibraryDir, String[] supportedAbis) throws java.io.IOException {
		try (ZipFile zip = new ZipFile(apkFile)) {
			Set<String> available = getABIsFromSingleApk(apkFile.getPath());
			if (available == null) throw new java.io.IOException("Cannot read APK ABIs");
			if (available.isEmpty()) return 0;
			String abi = null;
			for (String candidate : supportedAbis) if (available.contains(candidate)) { abi = candidate; break; }
			if (abi == null) return -1; // Never extract 32-bit libraries for a 64-bit process.
			if (!sharedLibraryDir.isDirectory() && !sharedLibraryDir.mkdirs()) throw new java.io.IOException("Cannot create native library directory");
			String prefix = "lib/" + abi + "/";
			Enumeration<? extends ZipEntry> entries = zip.entries();
			int restored = 0;
			while (entries.hasMoreElements()) {
				ZipEntry entry = entries.nextElement();
				String name = entry.getName();
				if (!name.startsWith(prefix) || entry.isDirectory() || !name.endsWith(".so")) continue;
				String leaf = name.substring(prefix.length());
				if (leaf.isEmpty() || leaf.contains("/") || leaf.contains("\\") || leaf.contains("..")) throw new java.io.IOException("Invalid native library entry");
				File target = new File(sharedLibraryDir, leaf);
				if (target.isFile() && target.length() == entry.getSize()) {
					java.util.zip.CRC32 existing = new java.util.zip.CRC32();
					try (java.io.InputStream input = new java.io.FileInputStream(target)) {
						byte[] buffer = new byte[32768]; int count;
						while ((count = input.read(buffer)) != -1) existing.update(buffer, 0, count);
					}
					if (existing.getValue() == entry.getCrc()) continue;
				}
				File temporary = File.createTempFile("native-", ".tmp", sharedLibraryDir);
				try {
					java.util.zip.CRC32 crc = new java.util.zip.CRC32();
					long size = 0;
					try (java.io.InputStream input = zip.getInputStream(entry); java.io.FileOutputStream output = new java.io.FileOutputStream(temporary)) {
						byte[] buffer = new byte[32768]; int count;
						while ((count = input.read(buffer)) != -1) { output.write(buffer, 0, count); crc.update(buffer, 0, count); size += count; }
					}
					if (size != entry.getSize() || crc.getValue() != entry.getCrc()) throw new java.io.IOException("Native library integrity mismatch");
					if (!temporary.setReadable(true, false) || !temporary.setExecutable(true, false)) throw new java.io.IOException("Cannot set native library permissions");
					if (!temporary.renameTo(target)) throw new java.io.IOException("Cannot install native library");
					restored++;
				} finally { if (temporary.exists()) temporary.delete(); }
			}
			VLog.i(TAG, "Native libraries ready: " + apkFile.getName() + " abi=" + abi + " restored=" + restored);
			return 1;
		}
	}

	private static int copyNativeBinariesBeforeL(File apkFile, File sharedLibraryDir) {
		try {
			return Reflect.on(NativeLibraryHelper.TYPE).call("copyNativeBinariesIfNeededLI", apkFile, sharedLibraryDir)
					.get();
		} catch (Throwable e) {
			e.printStackTrace();
		}
		return -1;
	}

	@TargetApi(Build.VERSION_CODES.LOLLIPOP)
	private static int copyNativeBinariesAfterL(File apkFile, File sharedLibraryDir) {
		try {
			Object handle = NativeLibraryHelper.Handle.create.call(apkFile);
			if (handle == null) {
				return -1;
			}

			String abi = null;
			Set<String> abiSet = getABIsFromApk(apkFile.getAbsolutePath());
			if (abiSet == null || abiSet.isEmpty()) {
				return 0;
			}
			boolean is64Bit = VMRuntime.is64Bit.call(VMRuntime.getRuntime.call());
			if (is64Bit && isVM64(abiSet)) {
				if (Build.SUPPORTED_64_BIT_ABIS.length > 0) {
					int abiIndex = NativeLibraryHelper.findSupportedAbi.call(handle, Build.SUPPORTED_64_BIT_ABIS);
					if (abiIndex >= 0) {
						abi = Build.SUPPORTED_64_BIT_ABIS[abiIndex];
					}
				}
			} else {
				if (Build.SUPPORTED_32_BIT_ABIS.length > 0) {
					int abiIndex = NativeLibraryHelper.findSupportedAbi.call(handle, Build.SUPPORTED_32_BIT_ABIS);
					if (abiIndex >= 0) {
						abi = Build.SUPPORTED_32_BIT_ABIS[abiIndex];
					}
				}
			}

			if (abi == null) {
				VLog.e(TAG, "Not match any abi [%s].", apkFile.getPath());
				return -1;
			}
			return NativeLibraryHelper.copyNativeBinaries.call(handle, sharedLibraryDir, abi);
		} catch (Throwable e) {
			VLog.d(TAG, "copyNativeBinaries with error : %s", e.getLocalizedMessage());
			e.printStackTrace();
		}

		return -1;
	}

	@TargetApi(Build.VERSION_CODES.LOLLIPOP)
	private static boolean isVM64(Set<String> supportedABIs) {
		if (Build.SUPPORTED_64_BIT_ABIS.length == 0) {
			return false;
		}

		if (supportedABIs == null || supportedABIs.isEmpty()) {
			return true;
		}

		for (String supportedAbi : supportedABIs) {
			if ("arm64-v8a".endsWith(supportedAbi) || "x86_64".equals(supportedAbi) || "mips64".equals(supportedAbi)) {
				return true;
			}
		}

		return false;
	}

	private static Set<String> getABIsFromApk(String apk) {
		// Handle split APK directories: path may be a directory containing base.apk + split APKs
		File apkPath = new File(apk);
		if (apkPath.isDirectory()) {
			Set<String> allABIs = new HashSet<>();
			File[] apkFiles = apkPath.listFiles((dir, name) -> name.endsWith(".apk"));
			if (apkFiles != null) {
				for (File f : apkFiles) {
					Set<String> abis = getABIsFromSingleApk(f.getAbsolutePath());
					if (abis != null) {
						allABIs.addAll(abis);
					}
				}
			}
			return allABIs.isEmpty() ? null : allABIs;
		}
		return getABIsFromSingleApk(apk);
	}

	private static Set<String> getABIsFromSingleApk(String apk) {
		try (ZipFile apkFile = new ZipFile(apk)) {
			Enumeration<? extends ZipEntry> entries = apkFile.entries();
			Set<String> supportedABIs = new HashSet<String>();
			while (entries.hasMoreElements()) {
				ZipEntry entry = entries.nextElement();
				String name = entry.getName();
				if (name.contains("../")) {
					continue;
				}
				if (name.startsWith("lib/") && !entry.isDirectory() && name.endsWith(".so")) {
					String supportedAbi = name.substring(name.indexOf("/") + 1, name.lastIndexOf("/"));
					supportedABIs.add(supportedAbi);
				}
			}
			return supportedABIs;
		} catch (Exception e) {
			e.printStackTrace();
		}

		return null;
	}

	public static boolean isApk64(String apk) {
		long start = SystemClock.elapsedRealtime();
		Set<String> abIsFromApk = getABIsFromApk(apk);
		System.out.println("pkg: " + apk + " abis: " + abIsFromApk + " cost: " + (SystemClock.elapsedRealtime() - start));
		return isVM64(abIsFromApk);
	}
}
