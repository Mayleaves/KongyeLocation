package com.lody.virtual.client.stub;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.util.Log;

/** Holds the foreground service only. No capture token or screen data enters this service. */
public final class MeetingShareService extends Service {
    private static final String CHANNEL = "meeting_screen_share";
    private static final int ID = 47211;
    private final Handler main = new Handler(Looper.getMainLooper());
    private IBinder owner;
    private IBinder.DeathRecipient death;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Bundle args = intent == null ? null : intent.getExtras();
        IBinder ready = args == null ? null : args.getBinder(MeetingShareActivity.READY);
        IBinder session = args == null ? null : args.getBinder(MeetingShareActivity.OWNER);
        if (session == null || ready == null || Build.VERSION.SDK_INT < 29) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        detachOwner();
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "会议屏幕共享",
                    NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop = PendingIntent.getService(this, startId,
                    new Intent(this, MeetingShareService.class).setAction("stop"),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
            Notification notification = new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_share)
                    .setContentTitle("企业微信会议 · 屏幕共享服务")
                    .setContentText("可通过系统共享提示停止共享，或关闭此服务。")
                    .setOngoing(true)
                    .addAction(new Notification.Action.Builder(null, "关闭服务", stop).build())
                    .build();
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            owner = session;
            death = () -> main.post(() -> stopSelf(startId));
            session.linkToDeath(death, 0);
            // Each handle closes only the start it belongs to, even after a new share.
            Messenger stopHandle = new Messenger(new Handler(Looper.getMainLooper(), message -> {
                stopSelf(startId);
                return true;
            }));
            notifyClient(session, Activity.RESULT_OK, stopHandle);
            notifyClient(ready, Activity.RESULT_OK, stopHandle);
        } catch (RemoteException | RuntimeException error) {
            Log.w(MeetingShareActivity.TAG, "Foreground failed: " + error.getClass().getSimpleName());
            try {
                notifyClient(ready, Activity.RESULT_CANCELED, null);
            } catch (RemoteException ignored) {
                // A dead requesting process needs no result.
            }
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    private static void notifyClient(IBinder target, int result, Messenger stop) throws RemoteException {
        Message message = Message.obtain();
        message.what = result;
        message.replyTo = stop;
        new Messenger(target).send(message);
    }

    private void detachOwner() {
        if (owner != null) {
            try { owner.unlinkToDeath(death, 0); } catch (java.util.NoSuchElementException ignored) {}
            owner = null;
        }
    }

    @Override public void onDestroy() {
        detachOwner();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
