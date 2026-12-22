package com.lody.virtual.client.hook.proxies.appops;

import android.annotation.TargetApi;
import android.content.Context;
import android.os.Build;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.Log;

import com.lody.virtual.client.hook.base.BinderInvocationProxy;
import com.lody.virtual.client.hook.base.MethodProxy;
import com.lody.virtual.client.hook.base.ReplaceLastPkgMethodProxy;
import com.lody.virtual.client.hook.base.StaticMethodProxy;

import java.lang.reflect.Method;
import java.lang.reflect.Field;

import mirror.com.android.internal.app.IAppOpsService;

/**
 * @author Lody
 *         <p>
 *         Fuck the AppOpsService.
 * @see android.app.AppOpsManager
 */
@TargetApi(Build.VERSION_CODES.KITKAT)
public class AppOpsManagerStub extends BinderInvocationProxy {

    public AppOpsManagerStub() {
        super(IAppOpsService.Stub.asInterface, Context.APP_OPS_SERVICE);
    }

    @Override
    protected void onBindMethods() {
        super.onBindMethods();
        addMethodProxy(new BaseMethodProxy("checkOperation", 1, 2));
        addMethodProxy(new BaseMethodProxy("checkOperationForDevice", 1, 2));
        addMethodProxy(new BaseMethodProxy("checkOperationRaw", 1, 2));
        // Android 17 AppOpsManager uses the device-aware raw query for its
        // cache, including Settings.canDrawOverlays. Always return the OS mode.
        addMethodProxy(new StaticMethodProxy("checkOperationRawForDevice") {
            @Override public Object call(Object who, Method method, Object... args) throws Throwable {
                if (args != null && args.length >= 3 && args[0] instanceof Integer
                        && args[1] instanceof Integer && args[2] instanceof String
                        && isAppProcess()) {
                    android.content.pm.ApplicationInfo guest =
                            com.lody.virtual.client.VClientImpl.get().getCurrentApplicationInfo();
                    if (guest != null && MeetingAppOps.isSelfQuery((int) args[0], (int) args[1],
                            (String) args[2], guest.packageName, getHostPkg(), getRealUid(),
                            getVUid(), getBaseVUid())) {
                        args[1] = getRealUid();
                        args[2] = getHostPkg();
                        // Guest attribution tags are not declared by the host.
                        if (args.length >= 5 && args[3] instanceof String) args[3] = null;
                    }
                }
                return method.invoke(who, args);
            }
        });
        addMethodProxy(new BaseMethodProxy("noteOperation", 1, 2));
        addMethodProxy(new BaseMethodProxy("startOperation", 2, 3));
        addMethodProxy(new BaseMethodProxy("finishOperation", 2, 3));
        addMethodProxy(new BaseMethodProxy("startWatchingMode", -1, 1));
        addMethodProxy(new BaseMethodProxy("checkPackage", 0, 1));
        addMethodProxy(new BaseMethodProxy("getOpsForPackage", 0, 1));
        addMethodProxy(new BaseMethodProxy("setMode", 1, 2));
        addMethodProxy(new BaseMethodProxy("checkAudioOperation", 2, 3));
        addMethodProxy(new BaseMethodProxy("setAudioRestriction", 2, -1));
        addMethodProxy(new ReplaceLastPkgMethodProxy("resetAllModes"));
        for (String name : new String[]{"noteProxyOperation", "noteProxyOperationWithState",
                "startProxyOperation", "startProxyOperationWithState",
                "finishProxyOperation", "finishProxyOperationWithState"}) {
            addMethodProxy(new ProxyOperation(name));
        }
    }

    @Override public void inject() throws Throwable {
        super.inject();
        // Recent Android also retains a process-wide service for cached AppOps queries.
        try {
            Field service = android.app.AppOpsManager.class.getDeclaredField("sService");
            service.setAccessible(true);
            service.set(null, getInvocationStub().getProxyInterface());
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w("KongyeAppOps", "Static service cache unavailable: " + error.getClass().getSimpleName());
        }
    }

    private static final class ProxyOperation extends StaticMethodProxy {
        ProxyOperation(String name) { super(name); }

        @Override public Object call(Object who, Method method, Object... args) throws Throwable {
            if (getAppPkg() == null) return method.invoke(who, args);
            // Preserve Android's return type and decision. Modern calls return SyncNotedAppOp,
            // not an integer, and carry both identities in an AttributionSourceState chain.
            for (int i = 0; i < args.length; i++) {
                Object source = args[i];
                if (source == null || !(source instanceof Parcelable)) continue;
                String type = source.getClass().getName();
                if (!"android.content.AttributionSource".equals(type)
                        && !"android.content.AttributionSourceState".equals(type)) continue;
                try {
                    Parcel parcel = Parcel.obtain();
                    Object copy;
                    try {
                        ((Parcelable) source).writeToParcel(parcel, 0);
                        parcel.setDataPosition(0);
                        Field creator = source.getClass().getField("CREATOR");
                        copy = ((Parcelable.Creator<?>) creator.get(null)).createFromParcel(parcel);
                    } finally { parcel.recycle(); }
                    Object state = copy;
                    if ("android.content.AttributionSource".equals(type)) {
                        Field field = copy.getClass().getDeclaredField("mAttributionSourceState");
                        field.setAccessible(true);
                        state = field.get(copy);
                    }
                    repairState(state, 0);
                    args[i] = copy;
                } catch (ReflectiveOperationException | RuntimeException error) {
                    Log.w("KongyeAppOps", "Unable to translate proxy identity: " + error.getClass().getSimpleName());
                }
            }
            // Pre-Android 12 uses (op, proxyPackage, proxiedUid, proxiedPackage).
            if (args.length >= 4 && args[1] instanceof String && args[2] instanceof Integer && args[3] instanceof String) {
                if (getAppPkg().equals(args[1])) args[1] = getHostPkg();
                int uid = (Integer) args[2];
                if (getAppPkg().equals(args[3]) && isOwnUid(uid)) { args[2] = getRealUid(); args[3] = getHostPkg(); }
            }
            return method.invoke(who, args);
        }

        private static boolean isOwnUid(int uid) {
            return uid == getRealUid() || uid == getVUid() || uid == getBaseVUid();
        }

        private static void repairState(Object state, int depth) throws ReflectiveOperationException {
            if (state == null || depth >= 16) return;
            Class<?> type = state.getClass();
            Field pkg = type.getField("packageName");
            Field uid = type.getField("uid");
            if (getAppPkg().equals(pkg.get(state)) && isOwnUid(uid.getInt(state))) {
                pkg.set(state, getHostPkg());
                uid.setInt(state, getRealUid());
                type.getField("attributionTag").set(state, null);
            }
            Object[] next = (Object[]) type.getField("next").get(state);
            if (next != null) for (Object child : next) repairState(child, depth + 1);
        }
    }

    private class BaseMethodProxy extends StaticMethodProxy {
        final int pkgIndex;
        final int uidIndex;

        BaseMethodProxy(String name, int uidIndex, int pkgIndex) {
            super(name);
            this.pkgIndex = pkgIndex;
            this.uidIndex = uidIndex;
        }

        @Override
        public boolean beforeCall(Object who, Method method, Object... args) {
            if (!isOwnRequest(args)) return true;
            if (pkgIndex != -1 && args.length > pkgIndex && args[pkgIndex] instanceof String) {
                args[pkgIndex] = getHostPkg();
            }
            if (uidIndex != -1 && args.length > uidIndex && args[uidIndex] instanceof Integer) {
                args[uidIndex] = getRealUid();
            }
            return true;
        }

        private boolean isOwnRequest(Object[] args) {
            if (pkgIndex >= 0 && args.length > pkgIndex && args[pkgIndex] instanceof String) {
                String pkg = (String) args[pkgIndex];
                if (!getHostPkg().equals(pkg) && !pkg.equals(getAppPkg())) return false;
            }
            if (uidIndex >= 0 && args.length > uidIndex && args[uidIndex] instanceof Integer) {
                int uid = (Integer) args[uidIndex];
                if (uid != getRealUid() && uid != getVUid() && uid != getBaseVUid()) return false;
            }
            return true;
        }

        @Override
        public Object call(Object who, Method method, Object... args) throws Throwable {
            Class<?> ret = method.getReturnType();
            if ((ret == int.class || ret == Integer.class)
                    && args != null && args.length > 0 && isOwnRequest(args) && isVirtualStorageOp(args[0])) {
                return 0; // AppOpsManager.MODE_ALLOWED (int-returning checkOperation only)
            }
            return super.call(who, method, args);
        }

        private boolean isVirtualStorageOp(Object opArg) {
            if (opArg instanceof Integer) {
                int op = (Integer) opArg;
                // OP_READ_EXTERNAL_STORAGE (59), OP_WRITE_EXTERNAL_STORAGE (60),
                // OP_READ_MEDIA_AUDIO (81), OP_READ_MEDIA_VIDEO (83), OP_READ_MEDIA_IMAGES (85)
                return op == 59 || op == 60 || op == 81 || op == 83 || op == 85;
            }
            if (opArg instanceof String) {
                String s = (String) opArg;
                return s.contains("external_storage") || s.contains("read_media_");
            }
            return false;
        }
    }
}
