package com.lody.virtual.client.hook;

import android.content.Context;
import android.util.Log;
import com.lody.virtual.client.core.InvocationStubManager;
import com.lody.virtual.client.hook.base.MethodInvocationProxy;
import com.lody.virtual.client.hook.proxies.location.LocationManagerStub;
import com.lody.virtual.client.hook.proxies.wifi.WifiManagerStub;
import com.lody.virtual.client.hook.proxies.appops.AppOpsManagerStub;
import java.lang.reflect.Field;

/** Repair managers cached before the guest app's binder proxy installation. */
public final class LocationServiceBinding {
    public static void repair(Context context) {
        bind(context,Context.LOCATION_SERVICE,LocationManagerStub.class);
        bind(context,Context.WIFI_SERVICE,WifiManagerStub.class);
        bind(context,Context.APP_OPS_SERVICE,AppOpsManagerStub.class);
    }
    private static void bind(Context context,String name,Class type) {
        try {
            Object manager=context.getSystemService(name);
            MethodInvocationProxy injector=(MethodInvocationProxy)InvocationStubManager.getInstance().findInjector(type);
            if(manager==null||injector==null||injector.getInvocationStub().getProxyInterface()==null)return;
            Field field=manager.getClass().getDeclaredField("mService");field.setAccessible(true);
            Object proxy=injector.getInvocationStub().getProxyInterface();
            if(field.get(manager)!=proxy) {
                field.set(manager,proxy);
                Log.i("KongyeLocationAudit","rebound cached manager="+name);
            }
        }catch(Throwable e){Log.w("KongyeLocationAudit","cached manager="+name+" error="+e.getClass().getSimpleName());}
    }
    private LocationServiceBinding(){}
}
