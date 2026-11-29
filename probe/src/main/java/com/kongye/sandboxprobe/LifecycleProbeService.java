package com.kongye.sandboxprobe;

import android.app.Service;
import android.content.Intent;
import android.os.*;

public final class LifecycleProbeService extends Service {
    private int starts, binds, unbinds, rebinds, destroys;
    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != 1) return super.onTransact(code,data,reply,flags);
            reply.writeNoException();
            reply.writeInt(starts); reply.writeInt(binds); reply.writeInt(unbinds); reply.writeInt(rebinds); reply.writeInt(destroys);
            return true;
        }
    };
    @Override public int onStartCommand(Intent intent,int flags,int id) { starts++; return START_NOT_STICKY; }
    @Override public IBinder onBind(Intent intent) { binds++; return binder; }
    @Override public boolean onUnbind(Intent intent) { unbinds++; return true; }
    @Override public void onRebind(Intent intent) { rebinds++; }
    @Override public void onDestroy() { destroys++; super.onDestroy(); }
}
