package com.lody.virtual.server.notification;

import android.annotation.TargetApi;
import android.app.Notification;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.RemoteViews;

import com.lody.virtual.helper.compat.SystemPropertiesCompat;
import com.lody.virtual.helper.utils.Reflect;

import static com.lody.virtual.os.VEnvironment.getPackageResourcePath;

/**
 * @author 247321543
 */
@TargetApi(Build.VERSION_CODES.LOLLIPOP)
/* package */ class NotificationCompatCompatV21 extends NotificationCompatCompatV14 {

    private static final String TAG = NotificationCompatCompatV21.class.getSimpleName();

    NotificationCompatCompatV21() {
        super();
    }

    @Override
    public boolean dealNotification(int id, Notification notification, String packageName) {
        Context appContext = getAppContext(packageName);
        return resolveRemoteViews(appContext, packageName, notification)
                || resolveRemoteViews(appContext, packageName, notification.publicVersion);
    }

    private boolean resolveRemoteViews(Context appContext, String packageName, Notification notification) {
        if (notification == null) {
            return false;
        }
        String sourcePath = null;
        PackageInfo packageInfo = getPackageInfo(packageName);
        ApplicationInfo host = getHostContext().getApplicationInfo();
        if (packageInfo != null) {
            sourcePath = packageInfo.applicationInfo.sourceDir;
        }
        if (TextUtils.isEmpty(sourcePath)) {
            sourcePath = getPackageResourcePath(packageName).getAbsolutePath();
        }

        boolean hasCustomRemoteViews = notification.contentView != null
                || notification.bigContentView != null
                || notification.headsUpContentView != null
                || notification.tickerView != null;

        // On Android 7.0+ (API 24+), standard notifications (e.g. text/MessagingStyle alerts)
        // have null RemoteViews and are rendered directly by SystemUI from notification.extras.
        // Synthesizing RemoteViews with a 0700 private guest sourceDir causes ColorOS / Android 14-16
        // SystemUI to fail with EACCES and silently drop the entire notification & red dot!
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || hasCustomRemoteViews) {
            getNotificationFixer().fixNotificationRemoteViews(appContext, notification);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            getNotificationFixer().fixIcon(notification.getSmallIcon(), appContext, packageInfo != null);
            getNotificationFixer().fixIcon(notification.getLargeIcon(), appContext, packageInfo != null);
            // Guarantee a valid host-owned or bitmap smallIcon so NotificationManagerService never drops it
            android.graphics.drawable.Icon small = notification.getSmallIcon();
            boolean validSmall = false;
            if (small != null) {
                try {
                    int t = mirror.android.graphics.drawable.Icon.mType.get(small);
                    if (t == mirror.android.graphics.drawable.Icon.TYPE_BITMAP
                            || t == mirror.android.graphics.drawable.Icon.TYPE_DATA) {
                        validSmall = true;
                    } else if (t == mirror.android.graphics.drawable.Icon.TYPE_RESOURCE) {
                        String resPkg = mirror.android.graphics.drawable.Icon.mString1.get(small);
                        validSmall = getHostContext().getPackageName().equals(resPkg);
                    }
                } catch (Throwable ignored) {
                }
            }
            if (!validSmall) {
                try {
                    android.graphics.drawable.Icon fallback =
                            android.graphics.drawable.Icon.createWithResource(getHostContext(), host.icon);
                    Reflect.on(notification).call("setSmallIcon", fallback);
                } catch (Throwable ignored) {
                }
            }
        } else if (appContext != null) {
            getNotificationFixer().fixIconImage(appContext.getResources(), notification.contentView, false, notification);
        }
        notification.icon = host.icon;

        ApplicationInfo safeAppInfo = Build.VERSION.SDK_INT >= 30
                ? new ApplicationInfo(host)
                : new ApplicationInfo(host);
        if (Build.VERSION.SDK_INT < 30) {
            safeAppInfo.packageName = packageName;
            safeAppInfo.publicSourceDir = sourcePath;
            safeAppInfo.sourceDir = sourcePath;
        }

        if (hasCustomRemoteViews) {
            if (appContext != null) {
                getNotificationFixer().fixRemoteViewActions(appContext, packageInfo != null, notification.contentView);
                getNotificationFixer().fixRemoteViewActions(appContext, packageInfo != null, notification.bigContentView);
                getNotificationFixer().fixRemoteViewActions(appContext, packageInfo != null, notification.headsUpContentView);
            }
            fixApplicationInfo(notification.tickerView, safeAppInfo);
            fixApplicationInfo(notification.contentView, safeAppInfo);
            fixApplicationInfo(notification.bigContentView, safeAppInfo);
            fixApplicationInfo(notification.headsUpContentView, safeAppInfo);
        }
        fixCustomNotificationOnColorOs(notification);
        Bundle bundle = Reflect.on(notification).get("extras");
        if (bundle != null) {
            if (Build.VERSION.SDK_INT >= 30) {
                bundle.putParcelable(EXTRA_BUILDER_APPLICATION_INFO, new ApplicationInfo(host));
            } else {
                bundle.putParcelable(EXTRA_BUILDER_APPLICATION_INFO, safeAppInfo);
            }
            bundle.putString("kongye.guest.pkg", packageName);
            bundle.putInt("kongye.guest.userId", com.lody.virtual.os.VUserHandle.myUserId());
            try {
                if (appContext != null) {
                    CharSequence appLabel = appContext.getApplicationInfo().loadLabel(getHostContext().getPackageManager());
                    if (!TextUtils.isEmpty(appLabel)) {
                        int count = com.lody.virtual.helper.compat.NotificationMessageCount.get(notification);
                        notification.number = count;
                        bundle.putCharSequence(Notification.EXTRA_SUB_TEXT, appLabel + " · " + count + " 条消息");
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (notification.number <= 0) {
            notification.number = 1;
        }
        return true;
    }

    private ApplicationInfo getApplicationInfo(Notification notification) {
        ApplicationInfo ai = getApplicationInfo(notification.tickerView);
        if (ai != null) {
            return ai;
        }
        ai = getApplicationInfo(notification.contentView);
        if (ai != null) {
            return ai;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            ai = getApplicationInfo(notification.bigContentView);
            if (ai != null) {
                return ai;
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ai = getApplicationInfo(notification.headsUpContentView);
            if (ai != null) {
                return ai;
            }
        }
        return null;
    }

    private ApplicationInfo getApplicationInfo(RemoteViews remoteViews) {
        if (remoteViews != null) {
            return mirror.android.widget.RemoteViews.mApplication.get(remoteViews);
        }
        return null;
    }

    private void fixApplicationInfo(RemoteViews remoteViews, ApplicationInfo ai) {
        if (remoteViews != null) {
            mirror.android.widget.RemoteViews.mApplication.set(remoteViews, ai);
        }
    }

    /**
     * http://bbs.coloros.com/thread-379265-1-1.html
     * https://www.coloros.com/thread-519347-1-1.html
     * @param notification the notification
     */
    private void fixCustomNotificationOnColorOs(Notification notification) {
        final String opporom = "ro.build.version.opporom";
        final String colorOsVersion = SystemPropertiesCompat.get(opporom, "");
        if (TextUtils.isEmpty(colorOsVersion)) {
            return;
        }

        // http://bbs.coloros.com/thread-311896-1-1.html
        // this can take effect also, but we do not use it.
        // notification.flags |= Notification.FLAG_ONGOING_EVENT;

        if (!colorOsVersion.toLowerCase().startsWith("v3")) {
            return;
        }
        if (notification.contentView != null) {
            notification.contentView = null;
        }
        if (notification.headsUpContentView != null) {
            notification.headsUpContentView = null;
        }
        if (notification.bigContentView != null) {
            notification.bigContentView = null;
        }
        if (notification.tickerView != null) {
            notification.tickerView = null;
        }
    }
}
