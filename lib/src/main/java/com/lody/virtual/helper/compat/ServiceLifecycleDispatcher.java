package com.lody.virtual.helper.compat;

import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Dispatches owned guest service lifecycle calls locally, including Android 17 binding tokens. */
public final class ServiceLifecycleDispatcher {
    private static final List<Binding> bindings = new ArrayList<>();
    private static final class Binding extends Binder {
        final IBinder service;
        final Intent intent;
        Binding(IBinder service, Intent intent) { this.service=service; this.intent=new Intent(intent); }
    }
    private static synchronized Binding binding(IBinder service, Intent intent) {
        for (Binding item : bindings) if (item.service.equals(service) && item.intent.filterEquals(intent)) return item;
        Binding item = new Binding(service,intent); bindings.add(item); return item;
    }
    public static synchronized Intent bindingIntent(IBinder token) {
        for (Binding item : bindings) if (item.equals(token)) return new Intent(item.intent);
        return null;
    }
    public static synchronized void clearService(IBinder token) {
        for (int i=bindings.size()-1; i>=0; i--) if (bindings.get(i).service.equals(token)) bindings.remove(i);
    }
    public static void bind(IInterface thread, IBinder service, Intent intent, boolean rebind, int processState) {
        invoke(thread,"scheduleBindService",new Class<?>[]{IBinder.class,IBinder.class,Intent.class,boolean.class,int.class,long.class},
                service,binding(service,intent),intent,rebind,processState,0L);
    }
    public static void unbind(IInterface thread, IBinder service, Intent intent) {
        invoke(thread,"scheduleUnbindService",new Class<?>[]{IBinder.class,IBinder.class,Intent.class},
                service,binding(service,intent),intent);
    }
    private static void invoke(IInterface thread,String name,Class<?>[] signature,Object... args) {
        try {
            Method method=Class.forName("android.app.IApplicationThread").getMethod(name,signature);
            method.invoke(thread,args);
            android.util.Log.i("KongyeService", "Dispatched local " + name);
        } catch (ReflectiveOperationException error) {
            Throwable cause=error instanceof InvocationTargetException ? ((InvocationTargetException)error).getTargetException() : error;
            throw new IllegalStateException("Unable to dispatch " + name,cause);
        }
    }
    private ServiceLifecycleDispatcher() { }
}
