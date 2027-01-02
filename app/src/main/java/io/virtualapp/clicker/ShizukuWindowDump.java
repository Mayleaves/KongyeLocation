package io.virtualapp.clicker;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** The same bounded window -a metadata, obtained through Binder without a dumpsys process. */
final class ShizukuWindowDump {
    private static final int MAX_BYTES = 256 * 1024;
    private final IBinder window;

    private ShizukuWindowDump(IBinder window) { this.window = window; }

    static ShizukuWindowDump discover() {
        try {
            Class<?> serviceManager = Class.forName("android.os.ServiceManager");
            Method getService = serviceManager.getDeclaredMethod("getService", String.class);
            getService.setAccessible(true);
            Object binder = getService.invoke(null, "window");
            return new ShizukuWindowDump(binder instanceof IBinder ? (IBinder) binder : null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return new ShizukuWindowDump(null);
        }
    }

    boolean available() { return window != null && window.isBinderAlive(); }

    byte[] read(long timeoutMs, BooleanSupplier cancelled) throws IOException, InterruptedException {
        if (!available() || timeoutMs <= 0 || cancelled.getAsBoolean()) return null;
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        try {
            // This is exactly what the fixed `dumpsys window -a` command requests. The
            // remote service owns a duplicated writer; the local writer closes immediately.
            window.dumpAsync(pipe[1].getFileDescriptor(), new String[]{"-a"});
            pipe[1].close();
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                StructPollfd descriptor = new StructPollfd();
                descriptor.fd = pipe[0].getFileDescriptor();
                descriptor.events = (short) (OsConstants.POLLIN | OsConstants.POLLHUP | OsConstants.POLLERR);
                while (!cancelled.getAsBoolean()) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) return null;
                    int available = input.available();
                    if (available > 0) {
                        int read = input.read(buffer, 0, Math.min(buffer.length, available));
                        if (read < 0) return output.toByteArray();
                        if (read > MAX_BYTES - output.size()) return null;
                        output.write(buffer, 0, read);
                        continue;
                    }
                    descriptor.revents = 0;
                    int waitMs = (int) Math.max(1L, Math.min(50L, TimeUnit.NANOSECONDS.toMillis(remaining) + 1L));
                    Os.poll(new StructPollfd[]{descriptor}, waitMs);
                    if ((descriptor.revents & (OsConstants.POLLERR | OsConstants.POLLNVAL)) != 0) return null;
                    if ((descriptor.revents & OsConstants.POLLHUP) != 0 && input.available() == 0) return output.toByteArray();
                }
                return null;
            }
        } catch (RemoteException | ErrnoException | RuntimeException unavailable) {
            return null;
        } finally {
            try { pipe[0].close(); } catch (IOException ignored) { }
            try { pipe[1].close(); } catch (IOException ignored) { }
        }
    }
}
