package io.virtualapp.clicker;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicBoolean;

import io.virtualapp.BuildConfig;
import rikka.shizuku.Shizuku;

/**
 * Optional transport only: no permission request, Manager launch, or playback on initialization/bind.
 * Lifecycle calls/callbacks use the existing main Looper. Blocking metadata/input calls require the
 * host's worker; this class creates no threads and permits only one pending/connected binding.
 */
public final class ClickerShizukuBridge {
    private static final String MANAGER_PACKAGE = "moe.shizuku.privileged.api";
    private static final String SERVICE_TAG = "clicker-input";
    private static final long BIND_TIMEOUT_MS = 10_000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Binding current;

    private ClickerShizukuBridge() { }

    public interface Listener {
        void onConnected();
        void onDisconnected();
    }

    public static boolean installed(Context context) {
        if (context == null) return false;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(MANAGER_PACKAGE, 0);
            return info != null && MANAGER_PACKAGE.equals(info.packageName);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    public static boolean running() {
        try { return Shizuku.pingBinder(); }
        catch (RuntimeException | LinkageError unavailable) { return false; }
    }

    /** v13 is required for the verifiable package Context constructor in the user service. */
    public static boolean supported() {
        try { return running() && !Shizuku.isPreV11() && Shizuku.getVersion() >= 13; }
        catch (RuntimeException | LinkageError unavailable) { return false; }
    }

    public static boolean granted() {
        try {
            return running() && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    /** Call ONLY from an explicit user permission button. True means submitted/already granted. */
    public static boolean requestPermission(Activity activity, int requestCode) {
        if (!onMain() || activity == null || activity.isFinishing() || activity.isDestroyed()
                || requestCode < 0 || !hostContext(activity) || !supported()) return false;
        try {
            if (!granted()) Shizuku.requestPermission(requestCode);
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    /** Main-thread request only; service startup is asynchronous and never waits for a snapshot. */
    public static boolean bind(Context context, Listener listener) {
        if (!onMain()) { ClickerDiagnostics.record(context, "shizuku bind-off-main"); return false; }
        if (listener == null || !hostContext(context) || !supported() || !granted()) {
            ClickerDiagnostics.record(context, "shizuku bind-precondition host=" + hostContext(context) + " supported=" + supported() + " granted=" + granted());
            release();
            return false;
        }
        Binding old = current;
        if (old != null && !old.closed && !old.cancelled && old.listener == listener) return true;
        if (old != null) releaseOnMain(old);
        final Binding binding;
        try {
            binding = new Binding(listener);
            current = binding;
            Shizuku.addBinderDeadListener(binding.shizukuDeath);
            binding.deadListenerRegistered = true;
            if (binding.cancelled) {
                releaseOnMain(binding);
                return false;
            }
            binding.bindRequested = true; // Also remove SDK connection state if bind throws.
            Shizuku.bindUserService(binding.args, binding);
            if (current != binding || binding.cancelled || binding.closed) {
                releaseOnMain(binding);
                return false;
            }
            MAIN.postAtTime(binding.timeout, binding, SystemClock.uptimeMillis() + BIND_TIMEOUT_MS);
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            ClickerDiagnostics.record(context, "shizuku bind-error=" + unavailable.getClass().getSimpleName() + ":" + unavailable.getMessage());
            Binding failed = current;
            if (failed != null) releaseOnMain(failed);
            return false;
        }
    }

    public static boolean connected() {
        Binding binding = current;
        return live(binding) && running();
    }

    /** Capability was probed on the metadata worker; this getter never calls Binder. */
    public static int inputCapabilities() {
        Binding binding = current;
        return live(binding) ? Math.max(0, binding.inputCapabilities) : 0;
    }

    public static boolean metadataDirect() {
        Binding binding = current;
        return live(binding) && binding.metadataDirect;
    }

    /** No overlay is exempted by this overload. Never call on the UI thread. */
    public static ClickerShellWindowSnapshot snapshot() { return snapshot(null); }

    public static ClickerShellWindowSnapshot snapshot(String ownWindowPrefix) {
        if (!ClickerShellWindowSnapshot.validOwnWindowPrefix(ownWindowPrefix)) {
            return ClickerShellWindowSnapshot.invalid();
        }
        Binding binding = workerBinding();
        if (binding == null || !binding.operation.compareAndSet(false, true)) {
            return ClickerShellWindowSnapshot.invalid();
        }
        try {
            IShizukuClickerInput remote = binding.remote;
            if (remote == null || !live(binding)) return ClickerShellWindowSnapshot.invalid();
            if (binding.inputCapabilities < 0) {
                binding.inputCapabilities = remote.inputCapabilities();
                binding.metadataDirect = remote.metadataDirect();
            }
            ClickerShellWindowSnapshot result = ClickerShellWindowSnapshot.decode(remote.snapshot(ownWindowPrefix));
            return live(binding) ? result : ClickerShellWindowSnapshot.invalid();
        } catch (RemoteException | RuntimeException | LinkageError unavailable) {
            postDisconnected(binding);
            return ClickerShellWindowSnapshot.invalid();
        } finally {
            binding.operation.set(false);
        }
    }

    public static boolean tap(ClickerShellWindowSnapshot snapshot, int x, int y) {
        return tap(snapshot, x, y, ClickerProfile.MIN_PRESS_MS, null);
    }

    /** False is not permission to retry: cancellation/death can race a completed system input. */
    public static boolean tap(ClickerShellWindowSnapshot snapshot, int x, int y, String ownWindowPrefix) {
        return tap(snapshot, x, y, ClickerProfile.MIN_PRESS_MS, ownWindowPrefix);
    }

    public static boolean tap(ClickerShellWindowSnapshot snapshot, int x, int y, int pressMs, String ownWindowPrefix) {
        if (snapshot == null || !snapshot.valid() || snapshot.keyboardVisible || x < 0 || y < 0 || !snapshot.contains(x, y)
                || pressMs < ClickerProfile.MIN_PRESS_MS || pressMs > ClickerProfile.MAX_PRESS_MS
                || snapshot.obstructed(x, y) || !ClickerShellWindowSnapshot.validOwnWindowPrefix(ownWindowPrefix)) {
            return false;
        }
        Binding binding = workerBinding();
        if (binding == null || !binding.operation.compareAndSet(false, true)) return false;
        try {
            IShizukuClickerInput remote = binding.remote;
            if (remote == null || !live(binding)) return false;
            boolean result = remote.tap(snapshot.component, snapshot.token, x, y, pressMs, ownWindowPrefix);
            return result && live(binding);
        } catch (RemoteException | RuntimeException | LinkageError unavailable) {
            postDisconnected(binding);
            return false;
        } finally {
            binding.operation.set(false);
        }
    }

    /** One fresh user-service window proof validates the whole plan and this one input. */
    public static boolean tapProfile(ClickerShellWindowSnapshot snapshot, int x, int y, int pressMs,
                                     String ownWindowPrefix, float[] points, int[] radii, float[] safeAndControls) {
        if (snapshot == null || !snapshot.valid() || snapshot.keyboardVisible || x < 0 || y < 0
                || !snapshot.contains(x, y) || snapshot.obstructed(x, y)
                || pressMs < ClickerProfile.MIN_PRESS_MS || pressMs > ClickerProfile.MAX_PRESS_MS
                || !ClickerShellWindowSnapshot.validOwnWindowPrefix(ownWindowPrefix)
                || points == null || radii == null || safeAndControls == null
                || radii.length == 0 || radii.length > ClickerProfile.MAX_POINTS
                || points.length != radii.length * 2 || safeAndControls.length != 8) return false;
        Binding binding = workerBinding();
        if (binding == null || !binding.operation.compareAndSet(false, true)) return false;
        try {
            IShizukuClickerInput remote = binding.remote;
            if (remote == null || !live(binding)) return false;
            return remote.tapProfile(snapshot.component, snapshot.token, x, y, pressMs,
                    ownWindowPrefix, points, radii, safeAndControls) && live(binding);
        } catch (RemoteException | RuntimeException | LinkageError unavailable) {
            postDisconnected(binding);
            return false;
        } finally {
            binding.operation.set(false);
        }
    }

    /** Invalidates workers/callbacks immediately, then removes the service on the main Looper. */
    public static void release() {
        Binding binding = current;
        if (binding == null) return;
        binding.cancelled = true;
        binding.closed = true;
        MAIN.removeCallbacksAndMessages(binding);
        if (onMain()) releaseOnMain(binding);
        else MAIN.post(() -> releaseOnMain(binding));
    }

    private static boolean hostContext(Context context) {
        try {
            return context != null && BuildConfig.APPLICATION_ID.equals(context.getPackageName())
                    && context.getApplicationInfo() != null && context.getApplicationInfo().uid == Process.myUid();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static boolean onMain() { return Looper.myLooper() == Looper.getMainLooper(); }

    private static boolean live(Binding binding) {
        if (binding == null) return false;
        IBinder binder = binding.binder; // Cleanup can clear the volatile field between worker reads.
        try {
            return current == binding && !binding.closed && !binding.cancelled
                    && binding.remote != null && binder != null && binder.isBinderAlive();
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private static Binding workerBinding() {
        if (onMain()) return null;
        Binding binding = current;
        if (!live(binding) || !supported() || !granted()) {
            if (binding != null) postDisconnected(binding);
            return null;
        }
        return binding;
    }

    private static void post(Binding binding, Runnable action) {
        if (current == binding && !binding.closed && !binding.cancelled) {
            MAIN.postAtTime(action, binding, SystemClock.uptimeMillis());
        }
    }

    private static void postDisconnected(Binding binding) { post(binding, () -> disconnectOnMain(binding)); }

    private static void connectedOnMain(Binding binding, IBinder binder) {
        if (current != binding || binding.closed || binding.cancelled) return;
        if (binder == null || !binder.isBinderAlive() || !supported() || !granted()) {
            disconnectOnMain(binding);
            return;
        }
        if (binding.binder != null) {
            if (binding.binder != binder) disconnectOnMain(binding);
            return; // Duplicate SDK connection notification never causes duplicate playback callbacks.
        }
        binding.binder = binder;
        try {
            binder.linkToDeath(binding.inputDeath, 0);
            binding.remote = IShizukuClickerInput.Stub.asInterface(binder);
        } catch (RemoteException | RuntimeException unavailable) {
            disconnectOnMain(binding);
            return;
        }
        if (!live(binding)) {
            disconnectOnMain(binding);
            return;
        }
        MAIN.removeCallbacks(binding.timeout);
        Listener listener = binding.listener;
        if (listener != null && !binding.cancelled) {
            try { listener.onConnected(); }
            catch (RuntimeException failure) { releaseOnMain(binding); }
        }
    }

    private static void disconnectOnMain(Binding binding) {
        if (current != binding || binding.closed || binding.cancelled) return;
        binding.closed = true;
        cleanupOnMain(binding);
        Listener listener = binding.listener;
        binding.listener = null;
        if (listener != null && current == binding && !binding.cancelled) {
            try { listener.onDisconnected(); }
            catch (RuntimeException ignored) { }
        }
        if (current == binding) current = null;
    }

    private static void releaseOnMain(Binding binding) {
        binding.cancelled = true;
        binding.closed = true;
        cleanupOnMain(binding);
        binding.listener = null;
        if (current == binding) current = null;
    }

    private static void cleanupOnMain(Binding binding) {
        if (binding.cleaned) return;
        binding.cleaned = true;
        MAIN.removeCallbacksAndMessages(binding);
        IBinder binder = binding.binder;
        binding.remote = null;
        binding.binder = null;
        if (binder != null) {
            try { binder.unlinkToDeath(binding.inputDeath, 0); }
            catch (RuntimeException ignored) { }
        }
        if (binding.deadListenerRegistered) {
            try { Shizuku.removeBinderDeadListener(binding.shizukuDeath); }
            catch (RuntimeException | LinkageError ignored) { }
        }
        if (binding.bindRequested) {
            try { Shizuku.unbindUserService(binding.args, binding, true); }
            catch (RuntimeException | LinkageError ignored) { }
        }
    }

    private static final class Binding implements ServiceConnection {
        final Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(BuildConfig.APPLICATION_ID, ShizukuClickerInputService.class.getName()))
                .tag(SERVICE_TAG).version(11).processNameSuffix("clicker_input").daemon(false);
        final AtomicBoolean operation = new AtomicBoolean();
        final Runnable timeout = () -> disconnectOnMain(this);
        final Shizuku.OnBinderDeadListener shizukuDeath = () -> postDisconnected(this);
        final IBinder.DeathRecipient inputDeath = () -> postDisconnected(this);
        Listener listener;
        volatile boolean closed;
        volatile boolean cancelled;
        volatile IShizukuClickerInput remote;
        volatile IBinder binder;
        volatile int inputCapabilities = -1;
        volatile boolean metadataDirect;
        boolean deadListenerRegistered;
        boolean bindRequested;
        boolean cleaned;

        Binding(Listener listener) { this.listener = listener; }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            post(this, () -> connectedOnMain(this, binder));
        }
        @Override public void onServiceDisconnected(ComponentName name) { postDisconnected(this); }
    }
}
