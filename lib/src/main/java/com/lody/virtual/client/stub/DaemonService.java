package com.lody.virtual.client.stub;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import com.lody.virtual.client.core.VirtualCore;

/**
 * Silent background keepalive service.
 * Does NOT post any permanent foreground notification or status-bar icon so KongyeLocation
 * only shows notifications & launcher red dots when a sandboxed app actually receives a message.
 */
public class DaemonService extends Service {

    private static final int LEGACY_NOTIFY_ID = 1001;
    private static final String LEGACY_CHANNEL_ID = "va_daemon";

    public static void startup(Context context) {
        purgeLegacyDaemonNotification(context);
        try {
            context.startService(new Intent(context, DaemonService.class));
        } catch (Throwable e) {
            Log.d("DaemonService", "Background startService skipped: " + e.getMessage());
        }
        if (VirtualCore.get().isServerProcess()) {
            try {
                DaemonJobService.scheduleJob(context);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void purgeLegacyDaemonNotification(Context context) {
        if (context == null) return;
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(LEGACY_NOTIFY_ID);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    nm.deleteNotificationChannel(LEGACY_CHANNEL_ID);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        purgeLegacyDaemonNotification(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public static final class InnerService extends Service {
        @Override
        public int onStartCommand(Intent intent, int flags, int startId) {
            stopSelf();
            return START_NOT_STICKY;
        }

        @Override
        public IBinder onBind(Intent intent) {
            return null;
        }
    }
}
