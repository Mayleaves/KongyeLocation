package com.lody.virtual.helper.compat;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.IInterface;
import android.text.TextUtils;
import android.util.Log;

import com.lody.virtual.client.VClientImpl;
import com.lody.virtual.client.env.SpecialComponentList;
import com.lody.virtual.os.VUserHandle;

import java.lang.ref.WeakReference;

import mirror.android.app.LoadedApk;

/** Keeps the framework's delivery acknowledgement and sender metadata intact. */
public final class GuestReceiverDispatcher {
    private GuestReceiverDispatcher() { }

    public static boolean install(IInterface innerReceiver) {
        // New Android deliveries carry assumeDelivered outside the legacy Binder interface.
        // Preserve InnerReceiver's identity so ApplicationThread can use that complete API.
        if (!LoadedApk.ReceiverDispatcher.InnerReceiver.Class.isInstance(innerReceiver)) return false;
        try {
            innerReceiver.getClass().getDeclaredMethod("performReceive", Intent.class, int.class,
                    String.class, Bundle.class, boolean.class, boolean.class, boolean.class,
                    int.class, int.class, String.class);
        } catch (NoSuchMethodException legacy) {
            return false;
        }
        WeakReference reference = LoadedApk.ReceiverDispatcher.InnerReceiver.mDispatcher.get(innerReceiver);
        Object dispatcher = reference != null ? reference.get() : null;
        if (dispatcher == null) return false;
        BroadcastReceiver receiver = LoadedApk.ReceiverDispatcher.mReceiver.get(dispatcher);
        if (!(receiver instanceof GuestReceiver)) {
            if (receiver == null) return false;
            GuestReceiver bridge = new GuestReceiver(receiver);
            LoadedApk.ReceiverDispatcher.mReceiver.set(dispatcher, bridge);
            if (LoadedApk.ReceiverDispatcher.mReceiver.get(dispatcher) != bridge) {
                throw new IllegalStateException("Unable to preserve native receiver dispatcher");
            }
        }
        return true;
    }

    public static Intent unwrap(Intent envelope) {
        if (envelope == null) return null;
        int uid = envelope.getIntExtra("_VA_|_uid_", -1);
        if (uid != -1 && uid != VClientImpl.get().getVUid()) return null;
        int user = envelope.getIntExtra("_VA_|_user_id_", -1);
        if (user != -1 && user != VUserHandle.myUserId()) return null;
        String pkg = VClientImpl.get().getCurrentPackage();
        String recipient = envelope.getStringExtra("_VA_|_creator_");
        if (recipient != null && !TextUtils.equals(pkg, recipient)) return null;
        ComponentName component = envelope.getParcelableExtra("_VA_|_component_");
        if (component != null && !TextUtils.equals(pkg, component.getPackageName())) return null;
        Intent intent = envelope.hasExtra("_VA_|_intent_")
                ? envelope.getParcelableExtra("_VA_|_intent_") : envelope;
        if (intent != null) SpecialComponentList.unprotectIntent(intent);
        return intent;
    }

    private static final class GuestReceiver extends BroadcastReceiver {
        private final BroadcastReceiver delegate;
        GuestReceiver(BroadcastReceiver delegate) { this.delegate = delegate; }

        @Override public void onReceive(Context context, Intent envelope) {
            Intent intent = unwrap(envelope);
            // Leave the native pending result attached on a rejected delivery, too.
            if (intent == null) return;
            PendingResult pending = goAsync();
            mirror.android.content.BroadcastReceiver.setPendingResult.call(delegate, pending);
            try {
                delegate.onReceive(context, intent);
            } finally {
                PendingResult remaining = mirror.android.content.BroadcastReceiver.getPendingResult.call(delegate);
                mirror.android.content.BroadcastReceiver.setPendingResult.call(delegate, (PendingResult) null);
                // A guest goAsync() keeps ownership; synchronous deliveries finish in native Args.run().
                mirror.android.content.BroadcastReceiver.setPendingResult.call(this, remaining);
                if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction()) || Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                    Log.i("KongyeReceiverBridge", "Delivered " + intent.getAction() + " receiver="
                            + delegate.getClass().getName() + " async=" + (remaining == null));
                }
            }
        }
    }
}
