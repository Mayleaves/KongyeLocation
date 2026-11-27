package com.lody.virtual.client.hook.providers;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;

import com.lody.virtual.client.VClientImpl;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.hook.base.MethodBox;
import com.lody.virtual.os.VUserHandle;

import java.lang.reflect.InvocationTargetException;

/**
 * Intercepts direct OEM launcher badge ContentProvider calls from guest apps (such as
 * ColorOS / OnePlus "content://com.android.badge" and Huawei "change_badge") and forwards the exact
 * unread count to the host's BadgeSyncReceiver so both the inner app card AND the outer KongyeLocation
 * desktop launcher icon display accurate red dots even when apps push messages silently.
 */
class BadgeProviderHook extends ExternalProviderHook {

    BadgeProviderHook(Object base) {
        super(base);
    }

    @Override
    public Bundle call(MethodBox methodBox, String method, String arg, Bundle extras) throws InvocationTargetException {
        if (!VirtualCore.get().isVAppProcess()) {
            return super.call(methodBox, method, arg, extras);
        }
        int count = -1;
        if (extras != null) {
            if ("setAppBadgeCount".equals(method) && extras.containsKey("app_badge_count")) {
                count = Math.max(0, extras.getInt("app_badge_count", 0));
            } else if ("change_badge".equals(method) && extras.containsKey("badgenumber")) {
                count = Math.max(0, extras.getInt("badgenumber", 0));
            }
        }
        if (count >= 0) {
            String guestPkg = VClientImpl.get().getCurrentPackage();
            int userId = VUserHandle.myUserId();
            Context hostCtx = VirtualCore.get().getContext();
            if (hostCtx != null && !TextUtils.isEmpty(guestPkg)) {
                try {
                    Intent b = new Intent("com.kongye.sandbox.BADGE_CHANGED");
                    b.setPackage(hostCtx.getPackageName());
                    b.putExtra("pkg", guestPkg);
                    b.putExtra("userId", userId);
                    b.putExtra("directCount", count);
                    hostCtx.sendBroadcast(b);
                } catch (Throwable ignored) {
                }
            }
            Bundle ok = new Bundle();
            ok.putBoolean("success", true);
            return ok;
        }
        return super.call(methodBox, method, arg, extras);
    }
}
