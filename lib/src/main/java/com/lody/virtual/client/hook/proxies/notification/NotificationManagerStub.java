package com.lody.virtual.client.hook.proxies.notification;

import android.os.Build;
import android.os.IInterface;

import com.lody.virtual.client.hook.base.Inject;
import com.lody.virtual.client.hook.base.MethodInvocationProxy;
import com.lody.virtual.client.hook.base.MethodInvocationStub;
import com.lody.virtual.client.hook.base.ReplaceCallingPkgMethodProxy;
import com.lody.virtual.client.hook.base.StaticMethodProxy;
import com.lody.virtual.client.hook.utils.MethodParameterUtils;
import com.lody.virtual.helper.compat.BuildCompat;
import com.lody.virtual.helper.utils.DeviceUtil;

import java.lang.reflect.Method;

import mirror.android.app.NotificationManager;
import mirror.android.widget.Toast;

/**
 * @author Lody
 * @see android.app.NotificationManager
 * @see android.widget.Toast
 */
@Inject(MethodProxies.class)
public class NotificationManagerStub extends MethodInvocationProxy<MethodInvocationStub<IInterface>> {

    public NotificationManagerStub() {
        super(new MethodInvocationStub<IInterface>(NotificationManager.getService.call()));
    }

    @Override
    protected void onBindMethods() {
        super.onBindMethods();
        addMethodProxy(new ReplaceCallingPkgMethodProxy("enqueueToast"));
        addMethodProxy(new ReplaceCallingPkgMethodProxy("cancelToast"));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            addMethodProxy(new ReplaceCallingPkgMethodProxy("removeAutomaticZenRules"));
            addMethodProxy(new ReplaceCallingPkgMethodProxy("getImportance"));
            addMethodProxy(new ReplaceCallingPkgMethodProxy("areNotificationsEnabled"));
            addMethodProxy(new ReplaceCallingPkgMethodProxy("setNotificationPolicy"));
            addMethodProxy(new ReplaceCallingPkgMethodProxy("getNotificationPolicy"));
            addMethodProxy(new ReplaceCallingPkgMethodProxy("isNotificationPolicyAccessGrantedForPackage"));
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            addMethodProxy(new HostPkgChannelProxy("createNotificationChannelGroups"));
            addMethodProxy(new HostPkgChannelProxy("getNotificationChannelGroups"));
            addMethodProxy(new HostPkgChannelProxy("deleteNotificationChannelGroup"));
            addMethodProxy(new HostPkgChannelProxy("createNotificationChannels"));
            addMethodProxy(new HostPkgChannelProxy("createNotificationChannelsForPackage"));
            addMethodProxy(new HostPkgChannelProxy("getNotificationChannels"));
            addMethodProxy(new HostPkgChannelProxy("getNotificationChannel"));
            addMethodProxy(new HostPkgChannelProxy("deleteNotificationChannel"));
        }
        if (DeviceUtil.isSamsung()) {
            addMethodProxy(new ReplaceCallingPkgMethodProxy("removeEdgeNotification"));
        }
    }

    private static final class HostPkgChannelProxy extends StaticMethodProxy {
        HostPkgChannelProxy(String name) {
            super(name);
        }

        @Override
        public boolean beforeCall(Object who, Method method, Object... args) {
            if (args != null) {
                String hostPkg = getHostPkg();
                int realUser = getRealUid() / 100000;
                for (int i = 0; i < args.length; i++) {
                    if (args[i] instanceof String) {
                        String s = (String) args[i];
                        if (isAppPkg(s)) {
                            args[i] = hostPkg;
                        }
                    } else if (args[i] instanceof Integer) {
                        int val = (Integer) args[i];
                        // userId args (0..999) map to real OS userId; uid args (>=10000) map to real host uid
                        if (val >= 0 && val < 1000) {
                            args[i] = realUser;
                        } else if (val >= 10000) {
                            args[i] = getRealUid();
                        }
                    }
                }
            }
            return super.beforeCall(who, method, args);
        }
    }

    @Override
    public void inject() throws Throwable {
        NotificationManager.sService.set(getInvocationStub().getProxyInterface());
        Toast.sService.set(getInvocationStub().getProxyInterface());
    }

    @Override
    public boolean isEnvBad() {
        return NotificationManager.getService.call() != getInvocationStub().getProxyInterface();
    }
}
