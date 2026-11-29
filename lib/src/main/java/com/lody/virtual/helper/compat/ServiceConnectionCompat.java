package com.lody.virtual.helper.compat;

import android.app.IServiceConnection;
import android.content.ComponentName;
import android.os.Build;
import android.os.IBinder;
import android.os.RemoteException;
import java.lang.reflect.InvocationTargetException;

/** Adapts the optional Binder session added to framework service connections. */
public final class ServiceConnectionCompat {
    public static void connected(IServiceConnection connection, ComponentName name,
                                 IBinder service, boolean dead) throws RemoteException {
        if (Build.VERSION.SDK_INT >= 37) {
            try {
                Class.forName("android.app.IServiceConnection").getMethod("connected",
                        ComponentName.class, IBinder.class, Class.forName("android.app.IBinderSession"),
                        boolean.class).invoke(connection, name, service, null, dead);
            } catch (ReflectiveOperationException error) {
                Throwable cause = error instanceof InvocationTargetException
                        ? ((InvocationTargetException) error).getTargetException() : error;
                if (cause instanceof RemoteException) throw (RemoteException) cause;
                throw new IllegalStateException("Unable to deliver service connection", cause);
            }
        } else if (Build.VERSION.SDK_INT >= 26) {
            mirror.android.app.IServiceConnectionO.connected.call(connection, name, service, dead);
        } else {
            connection.connected(name, service);
        }
    }
    private ServiceConnectionCompat() { }
}
