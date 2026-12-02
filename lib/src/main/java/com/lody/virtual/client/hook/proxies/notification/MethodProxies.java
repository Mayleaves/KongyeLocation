package com.lody.virtual.client.hook.proxies.notification;

import android.app.Notification;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.hook.base.MethodProxy;
import com.lody.virtual.client.hook.utils.MethodParameterUtils;
import com.lody.virtual.client.ipc.VNotificationManager;
import com.lody.virtual.helper.utils.ArrayUtils;

import java.lang.reflect.Method;

/**
 * Filters out silent/ongoing background service keepalive notifications from sandboxed apps
 * and delivers real user message notifications with unread badge broadcast sync.
 */
@SuppressWarnings("unused")
class MethodProxies {

    static class EnqueueNotification extends MethodProxy {

        @Override
        public String getMethodName() {
            return "enqueueNotification";
        }

        @Override
        public Object call(Object who, Method method, Object... args) throws Throwable {
            String pkg = (String) args[0];
            if (getHostPkg().equals(pkg)) {
                return method.invoke(who, args);
            }
            int notificationIndex = ArrayUtils.indexOfFirst(args, Notification.class);
            Notification notification = (Notification) args[notificationIndex];
            if (!isRealUserMessageNotification(notification)) {
                return 0;
            }
            int idIndex = ArrayUtils.indexOfFirst(args, Integer.class);
            int id = (int) args[idIndex];
            id = VNotificationManager.get().dealNotificationId(id, pkg, null, getAppUserId());
            args[idIndex] = id;
            if (!VNotificationManager.get().dealNotification(id, notification, pkg)) {
                return 0;
            }
            ensureHostChannelWithBadge(notification);
            VNotificationManager.get().addNotification(id, null, pkg, getAppUserId());
            args[0] = getHostPkg();
            fixTrailingOsUserId(args, idIndex);
            Object res = method.invoke(who, args);
            notifyHostBadgeBroadcast(pkg, getAppUserId(), true);
            return res;
        }
    }

    private static final String HOST_MSG_CHANNEL_ID = "kongye_msg_alert_v3";

    private static void fixTrailingOsUserId(Object[] args, int notificationIdIndex) {
        if (args == null || args.length == 0) return;
        int last = args.length - 1;
        if (last > notificationIdIndex && args[last] instanceof Integer) {
            args[last] = VirtualCore.get().myUid() / 100000;
        }
    }

    /**
     * Only allow genuine user-facing message/alert notifications through to Android SystemUI,
     * suppressing silent keepalive / foreground-service / empty status notifications.
     */
    private static boolean isRealUserMessageNotification(Notification notification) {
        if (notification == null) return false;

        boolean isCall = Notification.CATEGORY_CALL.equals(notification.category)
                || notification.fullScreenIntent != null;

        if (!isCall && (notification.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) {
            return false;
        }
        if (!isCall && (notification.flags & Notification.FLAG_ONGOING_EVENT) != 0
                && (notification.flags & Notification.FLAG_AUTO_CANCEL) == 0
                && TextUtils.isEmpty(notification.tickerText)) {
            return false;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                android.content.Context hostCtx = VirtualCore.get().getContext();
                if (hostCtx != null && !TextUtils.isEmpty(notification.getChannelId())) {
                    android.app.NotificationManager nm =
                            (android.app.NotificationManager) hostCtx.getSystemService(android.content.Context.NOTIFICATION_SERVICE);
                    if (nm != null) {
                        android.app.NotificationChannel ch = nm.getNotificationChannel(notification.getChannelId());
                        if (ch != null && ch.getImportance() <= android.app.NotificationManager.IMPORTANCE_MIN) {
                            return false;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        Bundle extras = notification.extras;
        boolean hasRichContent = false;
        if (extras != null) {
            CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
            CharSequence bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
            CharSequence sumText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT);
            Object lines = extras.get(Notification.EXTRA_TEXT_LINES);
            Object messages = Build.VERSION.SDK_INT >= 24 ? extras.get(Notification.EXTRA_MESSAGES) : null;
            hasRichContent = !TextUtils.isEmpty(title)
                    || !TextUtils.isEmpty(text)
                    || !TextUtils.isEmpty(bigText)
                    || !TextUtils.isEmpty(sumText)
                    || lines != null
                    || messages != null;
        }
        if (!hasRichContent && TextUtils.isEmpty(notification.tickerText)
                && notification.contentView == null && !isCall) {
            return false;
        }
        return true;
    }

    /**
     * Routes real guest message alerts onto a dedicated host channel created with
     * IMPORTANCE_HIGH and setShowBadge(true), because Android permanently locks channel
     * badge/importance flags once a guest app registers its own low-priority channel!
     */
    private static void ensureHostChannelWithBadge(Notification notification) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || notification == null) return;
        try {
            android.content.Context hostCtx = VirtualCore.get().getContext();
            if (hostCtx == null) return;
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) hostCtx.getSystemService(android.content.Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            android.app.NotificationChannel alertCh = nm.getNotificationChannel(HOST_MSG_CHANNEL_ID);
            if (alertCh == null) {
                alertCh = new android.app.NotificationChannel(
                        HOST_MSG_CHANNEL_ID, "应用新消息提醒", android.app.NotificationManager.IMPORTANCE_HIGH);
                alertCh.setShowBadge(true);
                alertCh.enableLights(true);
                nm.createNotificationChannel(alertCh);
            }
            com.lody.virtual.helper.utils.Reflect.on(notification).set("mChannelId", HOST_MSG_CHANNEL_ID);
            com.lody.virtual.helper.utils.Reflect.on(notification).set("mBadgeIcon", Notification.BADGE_ICON_SMALL);
            if (notification.number <= 0) {
                notification.number = 1;
            }
        } catch (Throwable ignored) {
        }
    }

    private static void notifyHostBadgeBroadcast(String pkg, int userId) {
        notifyHostBadgeBroadcast(pkg, userId, false);
    }

    private static void notifyHostBadgeBroadcast(String pkg, int userId, boolean posted) {
        try {
            android.content.Context hostCtx = VirtualCore.get().getContext();
            if (hostCtx != null) {
                android.content.Intent intent = new android.content.Intent("com.kongye.sandbox.BADGE_CHANGED");
                intent.setPackage(hostCtx.getPackageName());
                intent.putExtra("pkg", pkg);
                intent.putExtra("userId", userId);
                intent.putExtra("notificationPosted", posted);
                hostCtx.sendBroadcast(intent);
            }
        } catch (Throwable ignored) {
        }
    }

    /* package */ static class EnqueueNotificationWithTag extends MethodProxy {

        @Override
        public String getMethodName() {
            return "enqueueNotificationWithTag";
        }

        @Override
        public Object call(Object who, Method method, Object... args) throws Throwable {
            String pkg = (String) args[0];
            if (getHostPkg().equals(pkg)) {
                return method.invoke(who, args);
            }
            int notificationIndex = ArrayUtils.indexOfFirst(args, Notification.class);
            Notification notification = (Notification) args[notificationIndex];
            if (!isRealUserMessageNotification(notification)) {
                return 0;
            }
            int idIndex = ArrayUtils.indexOfFirst(args, Integer.class);
            int tagIndex = (Build.VERSION.SDK_INT >= 18 ? 2 : 1);
            int id = (int) args[idIndex];
            String tag = (String) args[tagIndex];

            id = VNotificationManager.get().dealNotificationId(id, pkg, tag, getAppUserId());
            tag = VNotificationManager.get().dealNotificationTag(id, pkg, tag, getAppUserId());
            args[idIndex] = id;
            args[tagIndex] = tag;

            if (!VNotificationManager.get().dealNotification(id, notification, pkg)) {
                return 0;
            }
            ensureHostChannelWithBadge(notification);
            VNotificationManager.get().addNotification(id, tag, pkg, getAppUserId());
            args[0] = getHostPkg();
            if (Build.VERSION.SDK_INT >= 18 && args[1] instanceof String) {
                args[1] = getHostPkg();
            }
            fixTrailingOsUserId(args, idIndex);
            Object res = method.invoke(who, args);
            notifyHostBadgeBroadcast(pkg, getAppUserId(), true);
            return res;
        }
    }

    /* package */ static class EnqueueNotificationWithTagPriority extends EnqueueNotificationWithTag {

        @Override
        public String getMethodName() {
            return "enqueueNotificationWithTagPriority";
        }
    }

    /* package */ static class CancelNotificationWithTag extends MethodProxy {

        @Override
        public String getMethodName() {
            return "cancelNotificationWithTag";
        }

        @Override
        public Object call(Object who, Method method, Object... args) throws Throwable {
            String pkg = MethodParameterUtils.replaceFirstAppPkg(args);
            if (getHostPkg().equals(pkg)) {
                return method.invoke(who, args);
            }

            int index_tag = 1;
            int index_id = 2;

            if (Build.VERSION.SDK_INT >= 30) {
                index_tag = 2;
                index_id = 3;
                if (args[1] instanceof String) {
                    args[1] = getHostPkg();
                }
            }

            String tag = (String) args[index_tag];
            int id = (int) args[index_id];

            id = VNotificationManager.get().dealNotificationId(id, pkg, tag, getAppUserId());
            tag = VNotificationManager.get().dealNotificationTag(id, pkg, tag, getAppUserId());

            args[index_tag] = tag;
            args[index_id] = id;
            fixTrailingOsUserId(args, index_id);
            Object res = method.invoke(who, args);
            notifyHostBadgeBroadcast(pkg, getAppUserId());
            return res;
        }
    }

    /* package */ static class CancelAllNotifications extends MethodProxy {

        @Override
        public String getMethodName() {
            return "cancelAllNotifications";
        }

        @Override
        public Object call(Object who, Method method, Object... args) throws Throwable {
            String pkg = MethodParameterUtils.replaceFirstAppPkg(args);
            if (VirtualCore.get().isAppInstalled(pkg)) {
                VNotificationManager.get().cancelAllNotification(pkg, getAppUserId());
                notifyHostBadgeBroadcast(pkg, getAppUserId());
                return 0;
            }
            return method.invoke(who, args);
        }
    }

    static class AreNotificationsEnabledForPackage extends MethodProxy {
        @Override
        public String getMethodName() {
            return "areNotificationsEnabledForPackage";
        }

        @Override
        public Object call(Object who, Method method, Object... args) throws Throwable {
            String pkg = (String) args[0];
            if (getHostPkg().equals(pkg)) {
                return method.invoke(who, args);
            }
            return VNotificationManager.get().areNotificationsEnabledForPackage(pkg, getAppUserId());
        }
    }

    static class SetNotificationsEnabledForPackage extends MethodProxy {
        @Override
        public String getMethodName() {
            return "setNotificationsEnabledForPackage";
        }

        @Override
        public Object call(Object who, Method method, Object... args) throws Throwable {
            String pkg = (String) args[0];
            if (getHostPkg().equals(pkg)) {
                return method.invoke(who, args);
            }
            int enableIndex = ArrayUtils.indexOfFirst(args, Boolean.class);
            boolean enable = (boolean) args[enableIndex];
            VNotificationManager.get().setNotificationsEnabledForPackage(pkg, enable, getAppUserId());
            return 0;
        }
    }
}
