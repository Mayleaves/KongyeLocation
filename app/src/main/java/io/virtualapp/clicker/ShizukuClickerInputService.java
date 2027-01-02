package io.virtualapp.clicker;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Process;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;

import io.virtualapp.BuildConfig;

/**
 * Shizuku user-service Binder, NOT an Android app Service. No receiver/content resolver is used.
 * The compile-time application ID keeps debug/release hosts separate. Only that verified UID can
 * read metadata or inject input. Target/task/virtual-user authorization remains the host's job.
 */
public final class ShizukuClickerInputService extends IShizukuClickerInput.Stub {
    private static final String HOST_PACKAGE = BuildConfig.APPLICATION_ID;
    private static final long COMMAND_TIMEOUT_MS = 1500;
    private static final long MAX_COMMAND_TIMEOUT_MS = 5000;
    private static final long PRESS_OVERHEAD_MS = 1500;
    private static final long CLEANUP_TIMEOUT_MS = 250;
    private static final long POLL_NS = TimeUnit.MILLISECONDS.toNanos(10);
    private static final int MAX_OUTPUT_BYTES = 256 * 1024;
    private final int hostUid;
    private final int qaProbeUid;
    private final ShizukuDirectInput directInput;
    private final ShizukuWindowDump windowDump;
    private final ScheduledThreadPoolExecutor inputWatchdog = newInputWatchdog();
    private final AtomicBoolean operation = new AtomicBoolean();
    private final Object processLock = new Object();
    private volatile boolean destroyed;
    private java.lang.Process child;

    /** Old managers cannot provide a verifiable Context, so this instance rejects input. */
    public ShizukuClickerInputService() { this(null); }

    /** Shizuku v13 supplies the hosting package Context, but this is still a shell/root process. */
    public ShizukuClickerInputService(Context context) {
        hostUid = resolveHostUid(context);
        qaProbeUid = resolveQaProbeUid(context);
        directInput = hostUid >= 10000 ? ShizukuDirectInput.discover() : null;
        windowDump = hostUid >= 10000 ? ShizukuWindowDump.discover() : null;
    }

    private static int resolveHostUid(Context context) {
        try {
            int serviceUid = Process.myUid();
            if ((serviceUid != 0 && serviceUid != 2000) || context == null
                    || !HOST_PACKAGE.equals(context.getPackageName())) return -1;
            PackageManager manager = context.getPackageManager();
            if (manager == null) return -1;
            ApplicationInfo info = manager.getApplicationInfo(HOST_PACKAGE, 0);
            ApplicationInfo contextInfo = context.getApplicationInfo();
            if (info == null || contextInfo == null || !info.enabled || info.uid < 10000
                    || !HOST_PACKAGE.equals(info.packageName) || !HOST_PACKAGE.equals(contextInfo.packageName)
                    || contextInfo.uid != info.uid) return -1;
            // Shared UIDs cannot prove that a Binder caller belongs exclusively to this host.
            String[] packages = manager.getPackagesForUid(info.uid);
            if (packages == null || packages.length != 1 || !HOST_PACKAGE.equals(packages[0])) return -1;
            return info.uid;
        } catch (PackageManager.NameNotFoundException | RuntimeException | LinkageError unavailable) {
            return -1;
        }
    }

    private static int resolveQaProbeUid(Context context) {
        if (!BuildConfig.DEBUG || !HOST_PACKAGE.endsWith(".lab") || context == null) return -1;
        try {
            ApplicationInfo probe = context.getPackageManager().getApplicationInfo("com.kongye.sandboxprobe", 0);
            return probe.enabled ? probe.uid : -1;
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) { return -1; }
    }

    private boolean ownedTarget(ClickerShellWindowSnapshot snapshot) {
        return snapshot.ownerUid == hostUid || (qaProbeUid >= 10000 && snapshot.ownerUid == qaProbeUid
                && snapshot.component.startsWith("com.kongye.sandboxprobe/"));
    }

    private boolean authorized() {
        return !destroyed && hostUid >= 10000 && Binder.getCallingUid() == hostUid;
    }

    @Override public int inputCapabilities() {
        return authorized() && directInput != null ? directInput.capabilities() : ShizukuDirectInput.UNAVAILABLE;
    }

    @Override public boolean metadataDirect() {
        return authorized() && windowDump != null && windowDump.available();
    }

    @Override public String snapshot(String ownWindowPrefix) {
        if (!authorized() || !ClickerShellWindowSnapshot.validOwnWindowPrefix(ownWindowPrefix)
                || !operation.compareAndSet(false, true)) return "";
        try {
            return readSnapshot(ownWindowPrefix).encode();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "";
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            return "";
        } finally {
            operation.set(false);
        }
    }

    @Override public boolean tap(String expectedComponent, String expectedToken, int x, int y, int pressMs,
                                  String ownWindowPrefix) {
        return tapInternal(expectedComponent, expectedToken, x, y, pressMs, ownWindowPrefix, null, null, null);
    }

    @Override public boolean tapProfile(String expectedComponent, String expectedToken, int x, int y, int pressMs,
                                       String ownWindowPrefix, float[] pointCoordinates, int[] radii, float[] safeAndControls) {
        if (pointCoordinates == null || radii == null || safeAndControls == null) return false;
        return tapInternal(expectedComponent, expectedToken, x, y, pressMs, ownWindowPrefix,
                pointCoordinates, radii, safeAndControls);
    }

    private boolean tapInternal(String expectedComponent, String expectedToken, int x, int y, int pressMs,
                                String ownWindowPrefix, float[] points, int[] radii, float[] safeAndControls) {
        if (!authorized() || expectedComponent == null || expectedComponent.length() > 512
                || expectedToken == null || expectedToken.length() > 16 || x < 0 || y < 0
                || pressMs < ClickerProfile.MIN_PRESS_MS || pressMs > ClickerProfile.MAX_PRESS_MS
                || !ClickerShellWindowSnapshot.validOwnWindowPrefix(ownWindowPrefix)
                || !operation.compareAndSet(false, true)) return false;
        try {
            // Never trust the host's old snapshot, a package-only match, or a nonfocused overlay.
            ClickerShellWindowSnapshot fresh = readSnapshot(ownWindowPrefix);
            if (!fresh.valid() || !ownedTarget(fresh) || fresh.keyboardVisible || !expectedComponent.equals(fresh.component) || !expectedToken.equals(fresh.token)
                    || !fresh.contains(x, y) || fresh.obstructed(x, y) || destroyed) return false;
            if (points != null) {
                java.util.List<ClickerGeometry.Bounds> blocked = new java.util.ArrayList<>();
                for (ClickerShellWindowSnapshot.Bounds b : fresh.blockers) {
                    blocked.add(new ClickerGeometry.Bounds(b.left, b.top, b.right, b.bottom));
                }
                if (!ClickerInputPlacement.allows(points, radii, safeAndControls,
                        new ClickerGeometry.Bounds(fresh.left, fresh.top, fresh.right, fresh.bottom), blocked, x, y)) return false;
            }
            if (directInput != null && directInput.capabilities() != ShizukuDirectInput.UNAVAILABLE) {
                // Keep the same fresh owner/component/token/keyboard/bounds checks. Only the
                // input transport changes: no Java input process is started for each tap.
                return directTap(x, y, pressMs, fresh.ownerUid);
            }
            // Fixed typed argv only. 1ms keeps the original tap command; longer presses use a
            // stationary swipe so the shell input command holds touch down for the typed duration.
            String[] argv = pressMs == ClickerProfile.MIN_PRESS_MS
                    ? new String[]{"/system/bin/input", "tap", Integer.toString(x), Integer.toString(y)}
                    : new String[]{"/system/bin/input", "swipe", Integer.toString(x), Integer.toString(y),
                            Integer.toString(x), Integer.toString(y), Integer.toString(pressMs)};
            byte[] result = execute(argv, commandTimeoutMs(pressMs));
            // Successful input tap is silent. A ROM may print a rejection while returning 0;
            // do not count that as completed input or probe it with another automatic tap.
            return result != null && result.length == 0 && !destroyed;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            return false;
        } finally {
            operation.set(false);
        }
    }

    private static ScheduledThreadPoolExecutor newInputWatchdog() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "clicker-input-timeout");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return executor;
    }

    private boolean directTap(int x, int y, int pressMs, int targetUid) {
        AtomicBoolean active = new AtomicBoolean(true);
        // A system Binder can stall even when it does not wait for app handling. Keep the
        // original operation deadline by terminating only this authorized user-service.
        // Never create another input thread or retry a potentially accepted DOWN.
        ScheduledFuture<?> timeout = inputWatchdog.schedule(() -> {
            if (active.compareAndSet(true, false)) {
                destroyed = true;
                System.exit(0);
            }
        }, commandTimeoutMs(pressMs), TimeUnit.MILLISECONDS);
        long identity = Binder.clearCallingIdentity();
        try {
            return directInput.tap(x, y, pressMs, targetUid) && !destroyed;
        } finally {
            Binder.restoreCallingIdentity(identity);
            active.set(false);
            timeout.cancel(false);
        }
    }

    private ClickerShellWindowSnapshot readSnapshot(String ownWindowPrefix)
            throws IOException, InterruptedException {
        // Authorization was checked before entering this method. Platform calls must use
        // this shell/root process's identity, not the incoming host application's identity.
        long identity = Binder.clearCallingIdentity();
        try {
            // Recent Android needs a full verbose dump to prove focus and frame together.
            byte[] output = windowDump != null && windowDump.available()
                    ? windowDump.read(COMMAND_TIMEOUT_MS, () -> destroyed)
                    : execute(new String[]{"/system/bin/dumpsys", "window", "-a"}, COMMAND_TIMEOUT_MS);
            if (output == null || destroyed) return ClickerShellWindowSnapshot.invalid();
            return ClickerShellWindowSnapshot.parse(new String(output, StandardCharsets.UTF_8), ownWindowPrefix, hostUid);
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    /** Bounded timeout covers the configured press duration while keeping a hard upper limit. */
    private static long commandTimeoutMs(int pressMs) {
        return Math.min(MAX_COMMAND_TIMEOUT_MS, Math.max(COMMAND_TIMEOUT_MS, (long) pressMs + PRESS_OVERHEAD_MS));
    }

    /** Only the fixed argv call sites above exist. No shell, arbitrary path, or extra service. */
    private byte[] execute(String[] argv, long timeoutMs) throws IOException, InterruptedException {
        final java.lang.Process process;
        synchronized (processLock) {
            if (destroyed || child != null) return null;
            process = new ProcessBuilder(argv).redirectErrorStream(true).start();
            child = process;
        }
        long timeout = Math.max(1L, Math.min(MAX_COMMAND_TIMEOUT_MS, timeoutMs));
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            InputStream stream = process.getInputStream();
            process.getOutputStream().close();
            byte[] buffer = new byte[4096];
            boolean exited = false;
            while (true) {
                long remaining = deadline - System.nanoTime();
                if (destroyed || Thread.currentThread().isInterrupted() || remaining <= 0) return null;
                // Only read bytes reported available: no blocking pipe reader or per-command threads.
                int available = stream.available();
                if (available > 0) {
                    int read = stream.read(buffer, 0, Math.min(buffer.length, available));
                    if (read > 0) {
                        if (read > MAX_OUTPUT_BYTES - output.size()) return null;
                        output.write(buffer, 0, read);
                    }
                    continue;
                }
                if (exited) return process.exitValue() == 0 ? output.toByteArray() : null;
                exited = process.waitFor(Math.min(POLL_NS, remaining), TimeUnit.NANOSECONDS);
            }
        } finally {
            boolean stopped = stopOwnProcess(process);
            closeProcessStreams(process);
            synchronized (processLock) {
                if (stopped && child == process) child = null;
                if (!stopped) destroyed = true; // Never accumulate another child after uncertain cleanup.
            }
        }
    }

    private static boolean stopOwnProcess(java.lang.Process process) {
        try {
            if (process.isAlive()) process.destroy();
            if (process.isAlive()) process.destroyForcibly();
            return process.waitFor(CLEANUP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return !process.isAlive();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static void closeProcessStreams(java.lang.Process process) {
        closeQuietly(process.getInputStream());
        closeQuietly(process.getErrorStream());
        closeQuietly(process.getOutputStream());
    }

    private static void closeQuietly(Closeable stream) {
        try { stream.close(); }
        catch (IOException | RuntimeException ignored) { }
    }

    @Override public void destroy() {
        int caller = Binder.getCallingUid();
        // Shizuku's own shell/root UID invokes this reserved lifecycle transaction on removal.
        // This exception can only terminate our service, never read metadata or issue input.
        if (caller != Process.myUid() && (hostUid < 10000 || caller != hostUid)) return;
        java.lang.Process process;
        synchronized (processLock) {
            destroyed = true;
            process = child;
        }
        if (process != null) {
            stopOwnProcess(process);
            closeProcessStreams(process);
        }
        System.exit(0);
    }
}
