package com.lody.virtual.client.stub;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.util.Log;
import android.widget.Toast;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.hook.proxies.am.TransactionHandlerStub;
import com.lody.virtual.client.ipc.ActivityClientRecord;
import com.lody.virtual.client.ipc.VActivityManager;

/** Only the system picker produces a grant. Never acquire or cache a projection here. */
public final class MeetingShareActivity extends Activity {
    static final String TAG = "KongyeShare";
    static final String OWNER = "owner", READY = "ready";
    private static final String MEETING = "com.tencent.wemeet.sdk.meeting.inmeeting.InMeetingActivity";
    private static final int PICK = 71;
    private static final int BACKGROUND_RESULT = 72;
    private static Messenger endSession;
    private static IBinder owner;
    private static IBinder pendingPicker;

    // A foreground handle belongs to this meeting, not proof of active capture.
    public static boolean hasShareHandle(Activity activity) {
        return endSession != null && owner != null
                && owner == mirror.android.app.Activity.mToken.get(activity);
    }

    private static void pauseAutoPip(IBinder token) {
        if (Build.VERSION.SDK_INT < 31) return;
        ActivityClientRecord record = VActivityManager.get().getActivityRecord(token);
        Activity activity = record == null ? null : record.activity;
        if (activity == null || activity.isDestroyed() || activity.isFinishing()) return;
        try {
            // The picker may return after onResume, before the user goes Home.
            activity.setPictureInPictureParams(new android.app.PictureInPictureParams.Builder()
                    .setAutoEnterEnabled(false).build());
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "Could not pause meeting auto-PiP");
        }
    }

    public static Intent route(Intent request, IBinder token, int code, String who) {
        if (Build.VERSION.SDK_INT < 29 || token == null || code < 0 || request.getComponent() == null
                || !"com.android.systemui".equals(request.getComponent().getPackageName())) return null;
        ActivityClientRecord r = VActivityManager.get().getActivityRecord(token);
        if (r == null || r.info == null || !"com.tencent.wework".equals(r.info.packageName)
                || !MEETING.equals(r.info.name)) return null;
        Context host = VirtualCore.get().getContext();
        MediaProjectionManager manager = host.getSystemService(MediaProjectionManager.class);
        if (manager == null || !request.getComponent().equals(manager.createScreenCaptureIntent().getComponent()))
            return null;
        // Binder and Message.replyTo are platform types. A ResultReceiver subclass in a
        // Bundle would require the guest to load a class from the host service.
        Binder picker = new Binder();
        Messenger meeting = new Messenger(new Handler(Looper.getMainLooper(), message -> {
            if (message.what == BACKGROUND_RESULT) {
                // Bind to this exact request and service start. The guest remaps UIDs.
                if (pendingPicker != picker || owner != token || endSession == null
                        || message.replyTo == null || !endSession.equals(message.replyTo)
                        || !(message.obj instanceof Intent)) return true;
                pendingPicker = null;
                ActivityClientRecord current = VActivityManager.get().getActivityRecord(token);
                Activity target = current == null ? null : current.activity;
                if (target == null || target.isFinishing() || target.isDestroyed()
                        || !MEETING.equals(target.getClass().getName())) return true;
                TransactionHandlerStub.deliverMeetingResult(token, who, code, (Intent) message.obj);
                return true;
            }
            if (message.replyTo != null) {
                if (owner == token) {
                    endSession = message.replyTo;
                    pauseAutoPip(token);
                    Log.i(TAG, "Meeting received foreground handle");
                } else {
                    stop(message.replyTo);
                }
            }
            return true;
        }));
        Bundle args = new Bundle();
        args.putBinder(OWNER, meeting.getBinder());
        owner = token;
        pendingPicker = picker;
        Log.i(TAG, "Opening system picker");
        return new Intent(host, MeetingShareActivity.class).putExtras(args)
                .putExtra("picker", new Intent(request));
    }

    public static void onMeetingResumed(Activity activity) {
        // If the normal result won the race, a late Messenger must do nothing.
        if (pendingPicker != null && MEETING.equals(activity.getClass().getName())
                && owner == mirror.android.app.Activity.mToken.get(activity)) pendingPicker = null;
    }

    public static void onMeetingDestroyed(Activity activity) {
        if (!MEETING.equals(activity.getClass().getName())) return;
        if (activity.isChangingConfigurations()) return;
        if (owner == null || owner != mirror.android.app.Activity.mToken.get(activity)) return;
        owner = null;
        pendingPicker = null;
        stop(endSession);
        endSession = null;
    }

    private static void stop(Messenger service) {
        if (service == null) return;
        try {
            service.send(Message.obtain());
        } catch (RemoteException ignored) {
            // Service process already gone.
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final MeetingShareFlow flow = new MeetingShareFlow();
    private final Runnable timeout = this::failed;
    private boolean waiting;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            if (state.getBoolean("waiting")) finish();
            return;
        }
        Intent picker = getIntent().getParcelableExtra("picker");
        MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
        if (picker == null || manager == null || picker.getComponent() == null
                || !picker.getComponent().equals(manager.createScreenCaptureIntent().getComponent())
                || getCallingActivity() == null
                || !getPackageName().equals(getCallingActivity().getPackageName())) {
            finish();
            return;
        }
        try {
            startActivityForResult(picker, PICK);
        } catch (RuntimeException e) {
            failed();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        flow.resumed();
    }

    @Override protected void onPause() {
        flow.paused();
        super.onPause();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK) return;
        if (result != RESULT_OK || data == null) {
            Log.i(TAG, "Picker cancelled");
            finish();
            return;
        }
        if (Build.VERSION.SDK_INT >= 34) {
            flow.granted();
            handler.postAtFrontOfQueue(flow::endTransaction);
        }
        waiting = true;
        handler.postDelayed(timeout, 6000);
        Bundle args = new Bundle();
        args.putBinder(OWNER, getIntent().getExtras().getBinder(OWNER));
        Messenger ready = new Messenger(new Handler(Looper.getMainLooper(), message -> {
            if (!waiting || isDestroyed() || isFinishing()) {
                stop(message.replyTo);
                return true;
            }
            handler.removeCallbacks(timeout);
            if (message.what != RESULT_OK || message.replyTo == null) {
                failed();
                return true;
            }
            waiting = false;
            Log.i(TAG, "Foreground ready, returning picker result");
            if (Build.VERSION.SDK_INT >= 34 && flow.takeSwitch() && data.getIdentifier() == null) {
                setResult(RESULT_OK, forwardWhilePaused(data, message.replyTo));
            } else {
                setResult(RESULT_OK, data);
            }
            finish();
            return true;
        }));
        args.putBinder(READY, ready.getBinder());
        try {
            startForegroundService(new Intent(this, MeetingShareService.class).putExtras(args));
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot start service: " + e.getClass().getSimpleName());
            failed();
        }
    }

    private Intent forwardWhilePaused(Intent data, Messenger service) {
        // Retain the ordinary system delivery as fallback. The guest consumes
        // this identifier only if it has already dispatched this exact result.
        Intent tagged = new Intent(data).setIdentifier(java.util.UUID.randomUUID().toString());
        Message result = Message.obtain(null, BACKGROUND_RESULT, tagged);
        result.replyTo = service;
        try {
            new Messenger(getIntent().getExtras().getBinder(OWNER)).send(result);
            Log.i(TAG, "Picker returned behind selected task");
            return tagged;
        } catch (RemoteException | RuntimeException unavailable) {
            Log.w(TAG, "Using normal picker return");
            return data;
        }
    }

    private void failed() {
        waiting = false;
        Toast.makeText(this, "无法启动屏幕共享，请返回会议重试", Toast.LENGTH_LONG).show();
        finish();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("waiting", waiting);
    }

    @Override protected void onDestroy() {
        waiting = false;
        handler.removeCallbacks(timeout);
        super.onDestroy();
    }
}
