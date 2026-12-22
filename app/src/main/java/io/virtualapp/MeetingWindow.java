package io.virtualapp;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;
import android.util.Rational;

import com.lody.virtual.client.core.VirtualCore;

import java.io.File;
import java.io.IOException;
import java.util.WeakHashMap;

/** Opt-in system picture-in-picture for WeCom meetings. No media capture. */
public final class MeetingWindow {
    private static final String TAG = "KongyeMeeting";
    private static final String MEETING = "com.tencent.wemeet.sdk.meeting.inmeeting.InMeetingActivity";
    private static final WeakHashMap<Activity, Boolean> configured = new WeakHashMap<>();

    private static final WeakHashMap<Activity, Boolean> offeredMic = new WeakHashMap<>();

    private MeetingWindow() {}

    private static void offerMicrophone(Activity guest, Context host) {
        if (offeredMic.put(guest, true) != null || host.checkSelfPermission(
                android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return;
        android.view.View decor = guest.getWindow().getDecorView();
        Runnable show = () -> {
            if (guest.isFinishing() || guest.isDestroyed() || guest.isInPictureInPictureMode()
                    || !guest.hasWindowFocus()) {
                offeredMic.remove(guest);
                return;
            }
            try {
                guest.startActivity(new android.content.Intent(host, MeetingMicrophoneActivity.class));
            } catch (RuntimeException unavailable) {
                Log.w(TAG, "Microphone prompt unavailable");
            }
        };
        if (guest.hasWindowFocus()) {
            decor.post(show);
        } else {
            decor.getViewTreeObserver().addOnWindowFocusChangeListener(
                    new android.view.ViewTreeObserver.OnWindowFocusChangeListener() {
                        @Override public void onWindowFocusChanged(boolean focused) {
                            if (!focused) return;
                            decor.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
                            decor.post(show);
                        }
                    });
        }
    }

    static boolean supported(Context host) {
        return Build.VERSION.SDK_INT >= 31
                && host.getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    // The launcher and the guest do not share a SharedPreferences cache.
    private static File option(Context host) {
        return new File(host.getNoBackupFilesDir(), "meeting-auto-pip");
    }

    static boolean enabled(Context host) {
        return option(host).isFile();
    }

    static boolean setEnabled(Context host, boolean enable) {
        try {
            File file = option(host);
            if (enable) file.createNewFile();
            else if (file.exists() && !file.delete()) return false;
            return file.isFile() == enable;
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    public static void onPause(Activity guest) {
        if (MEETING.equals(guest.getClass().getName()) && MeetingPermissions.WECOM.equals(guest.getPackageName())) {
            MeetingMicFeedback.detach(guest);
        }
    }

    public static void onResume(Activity guest) {
        if (Build.VERSION.SDK_INT < 31 || !MEETING.equals(guest.getClass().getName())
                || !MeetingPermissions.WECOM.equals(guest.getPackageName())) return;
        try {
            Context host = VirtualCore.get().getContext();
            if (guest.isInPictureInPictureMode()) return;
            MeetingMicFeedback.attach(guest);
            offerMicrophone(guest, host);
            if (!supported(host)) return;
            boolean auto = enabled(host)
                    && !com.lody.virtual.client.stub.MeetingShareActivity.hasShareHandle(guest);
            if (!auto && !configured.containsKey(guest)) return;
            boolean landscape = guest.getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            guest.setPictureInPictureParams(new PictureInPictureParams.Builder()
                    .setAutoEnterEnabled(auto)
                    .setAspectRatio(landscape ? new Rational(16, 9) : new Rational(9, 16))
                    .build());
            if (auto) configured.put(guest, true);
            else configured.remove(guest);
        } catch (RuntimeException e) {
            Log.w(TAG, "Meeting window unavailable: " + e.getClass().getSimpleName());
        }
    }
}
