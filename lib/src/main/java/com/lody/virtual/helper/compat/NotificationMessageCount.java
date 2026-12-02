package com.lody.virtual.helper.compat;

import android.app.Notification;
import android.os.Parcelable;

/** Counts only unread information supplied in the notification itself. */
public final class NotificationMessageCount {
    public static int get(Notification notification) {
        int count = Math.max(1, notification.number);
        if (notification.extras != null) {
            Parcelable[] messages = notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            CharSequence[] lines = notification.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (messages != null) count = Math.max(count, messages.length);
            if (lines != null) count = Math.max(count, lines.length);
        }
        return count;
    }
    private NotificationMessageCount() { }
}
