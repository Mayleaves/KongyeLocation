package io.virtualapp.ui;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import io.virtualapp.R;
import io.virtualapp.SandboxActivity;
import io.virtualapp.home.AppNames;
import io.virtualapp.home.CloneNameStore;

/**
 * Computes real-time unread notification counts for each sandboxed app (pkg, userId)
 * by combining active Android StatusBarNotifications with intercepted direct OEM badge counts
 * (e.g., guest apps calling ColorOS/Huawei badge providers), and guarantees both the inner app tile
 * AND the outer KongyeLocation launcher icon show red dots on ColorOS / Sony / Huawei / AOSP.
 */
public final class UnreadBadgeHelper {

    public static final String ACTION_BADGE_CHANGED = "com.kongye.sandbox.BADGE_CHANGED";
    private static final String DIRECT_BADGE_PREFS = "kongye_direct_badges";
    private static final String CARRIER_CHANNEL_ID = "kongye_badge_dot_v1";
    private static final int CARRIER_NOTIFICATION_ID = 0x4B594247;

    private UnreadBadgeHelper() {
    }

    public static void recordDirectBadgeCount(Context context, String pkg, int userId, int count) {
        if (context == null || TextUtils.isEmpty(pkg)) return;
        SharedPreferences sp = context.getSharedPreferences(DIRECT_BADGE_PREFS, Context.MODE_PRIVATE);
        String key = appKey(pkg, userId);
        sp.edit().putInt(key, Math.max(0, count)).apply();
    }

    public static void onGuestNotificationPosted(Context context, String pkg, int userId) {
        SharedPreferences sp = context.getSharedPreferences(DIRECT_BADGE_PREFS, Context.MODE_PRIVATE);
        String key = appKey(pkg, userId);
        // A read-all report belongs to the previous batch, not a newly arriving message.
        if (sp.contains(key) && sp.getInt(key, -1) == 0) sp.edit().remove(key).apply();
    }

    public static Map<String, Integer> queryActiveCounts(Context context) {
        Map<String, Integer> counts = new HashMap<>();
        Map<String, Integer> summaries = new HashMap<>();
        if (context == null) return counts;

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            StatusBarNotification[] active = null;
            try {
                active = nm.getActiveNotifications();
            } catch (Throwable ignored) {
            }
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    if (sbn == null || sbn.getId() == CARRIER_NOTIFICATION_ID) continue;
                    Notification n = sbn.getNotification();
                    if (n == null) continue;
                    if ((n.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) {
                        continue;
                    }
                    if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0
                            && (n.flags & Notification.FLAG_AUTO_CANCEL) == 0) {
                        continue;
                    }

                    String guestPkg = null;
                    int userId = 0;

                    String tag = sbn.getTag();
                    if (!TextUtils.isEmpty(tag) && tag.contains("@")) {
                        int at = tag.lastIndexOf('@');
                        try {
                            userId = Integer.parseInt(tag.substring(at + 1));
                        } catch (NumberFormatException ignored) {
                        }
                        String left = tag.substring(0, at);
                        int colon = left.indexOf(':');
                        guestPkg = colon > 0 ? left.substring(0, colon) : left;
                    }

                    if (n.extras != null) {
                        if (TextUtils.isEmpty(guestPkg)) {
                            guestPkg = n.extras.getString("kongye.guest.pkg");
                        }
                        if (n.extras.containsKey("kongye.guest.userId") && (TextUtils.isEmpty(tag) || !tag.contains("@"))) {
                            userId = n.extras.getInt("kongye.guest.userId", userId);
                        }
                    }
                    if (TextUtils.isEmpty(guestPkg) || context.getPackageName().equals(guestPkg)) {
                        continue;
                    }

                    int num = com.lody.virtual.helper.compat.NotificationMessageCount.get(n);
                    String key = appKey(guestPkg, userId);
                    if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
                        Integer previous = summaries.get(key);
                        summaries.put(key, Math.max(previous == null ? 0 : previous, num));
                        continue;
                    }
                    Integer prev = counts.get(key);
                    counts.put(key, (prev != null ? prev : 0) + num);
                }
            }
        }

        for (Map.Entry<String, Integer> entry : summaries.entrySet()) {
            Integer childCount = counts.get(entry.getKey());
            counts.put(entry.getKey(), Math.max(childCount == null ? 0 : childCount, entry.getValue()));
        }

        // Merge direct badge counts reported by guest apps via OEM badge providers
        SharedPreferences directSp = context.getSharedPreferences(DIRECT_BADGE_PREFS, Context.MODE_PRIVATE);
        Map<String, ?> allDirect = directSp.getAll();
        if (allDirect != null) {
            for (Map.Entry<String, ?> entry : allDirect.entrySet()) {
                if (entry.getValue() instanceof Integer) {
                    int directVal = (Integer) entry.getValue();
                    // Explicit app unread reports include partial reads and read-all (zero).
                    if (directVal > 0) counts.put(entry.getKey(), directVal);
                    else counts.remove(entry.getKey());
                }
            }
        }
        return counts;
    }

    public static String appKey(String pkg, int userId) {
        return userId + "|" + pkg;
    }

    public static void syncLauncherBadge(Context context, Map<String, Integer> counts) {
        if (context == null) return;
        int total = 0;
        if (counts != null) {
            for (Integer c : counts.values()) {
                if (c != null && c > 0) total += c;
            }
        }
        ComponentName launcherComp = UiKit.getActiveLauncherComponent(context);

        syncGuestNotificationLabels(context, counts);
        // 1. Ensure ColorOS / Android 12-16 native notification-dot has a badgeable SBN when total > 0
        syncBadgeCarrierNotification(context, counts);

        // 2. Sony Xperia Home Launcher badge
        try {
            if (!SonyLauncherBadge.publish(context, launcherComp, total)) {
                Intent sony = new Intent("com.sonyericsson.home.action.UPDATE_BADGE");
                sony.putExtra("com.sonyericsson.home.intent.extra.badge.ACTIVITY_NAME", launcherComp.getClassName());
                sony.putExtra("com.sonyericsson.home.intent.extra.badge.SHOW_MESSAGE", total > 0);
                sony.putExtra("com.sonyericsson.home.intent.extra.badge.MESSAGE", String.valueOf(total));
                sony.putExtra("com.sonyericsson.home.intent.extra.badge.PACKAGE_NAME", context.getPackageName());
                context.sendBroadcast(sony);
            }
        } catch (Throwable ignored) {
        }

        // 3. OnePlus / OPPO ColorOS Launcher badge
        try {
            Bundle extras = new Bundle();
            extras.putInt("app_badge_count", total);
            context.getContentResolver().call(
                    Uri.parse("content://com.android.badge/badge"),
                    "setAppBadgeCount", null, extras);
        } catch (Throwable ignored) {
        }

        // 4. Huawei / Honor Launcher badge
        try {
            Bundle hw = new Bundle();
            hw.putString("package", context.getPackageName());
            hw.putString("class", launcherComp.getClassName());
            hw.putInt("badgenumber", total);
            context.getContentResolver().call(
                    Uri.parse("content://com.huawei.android.launcher.settings/badge/"),
                    "change_badge", null, hw);
        } catch (Throwable ignored) {
        }
    }

    private static void syncBadgeCarrierNotification(Context context, Map<String, Integer> counts) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        try {
            Map<String, Integer> fallback = new TreeMap<>();
            if (counts != null) for (Map.Entry<String, Integer> entry : counts.entrySet()) {
                if (entry.getValue() != null && entry.getValue() > 0) fallback.put(entry.getKey(), entry.getValue());
            }
            if (fallback.isEmpty()) {
                nm.cancel(CARRIER_NOTIFICATION_ID);
                return;
            }
            // Check if there is already at least one real guest message notification in the shade
            StatusBarNotification[] active = nm.getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    if (sbn == null || sbn.getId() == CARRIER_NOTIFICATION_ID) continue;
                    Notification n = sbn.getNotification();
                    if (n != null && n.extras != null && n.extras.containsKey("kongye.guest.pkg")) {
                        if ((n.flags & (Notification.FLAG_FOREGROUND_SERVICE | Notification.FLAG_ONGOING_EVENT)) == 0) {
                            fallback.remove(appKey(n.extras.getString("kongye.guest.pkg"),
                                    n.extras.getInt("kongye.guest.userId", 0)));
                        }
                    }
                }
            }

            if (fallback.isEmpty()) {
                nm.cancel(CARRIER_NOTIFICATION_ID);
                return;
            }
            int totalUnread = 0;
            List<String> lines = new ArrayList<>();
            Map<String, String> names = AppNames.snapshot(context);
            for (Map.Entry<String, Integer> entry : fallback.entrySet()) {
                totalUnread += entry.getValue();
                String key = entry.getKey();
                int separator = key.indexOf('|');
                String pkg = separator >= 0 ? key.substring(separator + 1) : key;
                int userId = separator > 0 ? Integer.parseInt(key.substring(0, separator)) : 0;
                String label = appLabel(context, names, pkg, userId);
                lines.add(label + " · " + entry.getValue() + " 条未读消息");
            }

            // Guest app reported unread messages silently via direct badge API without a status-bar SBN:
            // Keep a quiet summary until the app reports that its messages have been read.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = nm.getNotificationChannel(CARRIER_CHANNEL_ID);
                if (ch == null) {
                    ch = new NotificationChannel(
                            CARRIER_CHANNEL_ID, "未读消息桌面红点", NotificationManager.IMPORTANCE_LOW);
                    ch.setShowBadge(true);
                    ch.setSound(null, null);
                    ch.enableVibration(false);
                    nm.createNotificationChannel(ch);
                }
            }
            Intent openHome = new Intent(context, SandboxActivity.class);
            openHome.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int piFlags = Build.VERSION.SDK_INT >= 23
                    ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                    : PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent pi = PendingIntent.getActivity(context, 0, openHome, piFlags);

            Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(context, CARRIER_CHANNEL_ID)
                    : new Notification.Builder(context);
            builder.setSmallIcon(context.getApplicationInfo().icon)
                    .setContentTitle(lines.size() == 1 ? lines.get(0)
                            : lines.size() + " 个应用 · " + totalUnread + " 条未读消息")
                    .setContentText(TextUtils.join("；", lines))
                    .setNumber(totalUnread)
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(false)
                    .setContentIntent(pi);
            if (lines.size() > 1) {
                Notification.InboxStyle style = new Notification.InboxStyle();
                for (String line : lines) style.addLine(line);
                builder.setStyle(style);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setBadgeIconType(Notification.BADGE_ICON_SMALL);
            }
            nm.notify(CARRIER_NOTIFICATION_ID, builder.build());
        } catch (Throwable ignored) {
        }
    }

    private static String appLabel(Context context, Map<String, String> names, String pkg, int userId) {
        return CloneNameStore.displayName(names, pkg, userId, originalAppLabel(context, pkg, userId));
    }

    private static String originalAppLabel(Context context, String pkg, int userId) {
        try {
            CharSequence label = context.getPackageManager().getApplicationLabel(
                    context.getPackageManager().getApplicationInfo(pkg, 0));
            if (!TextUtils.isEmpty(label)) return label.toString();
        } catch (Exception ignored) { }
        try {
            com.lody.virtual.remote.InstalledAppInfo info =
                    com.lody.virtual.client.core.VirtualCore.get().getInstalledAppInfo(pkg, 0);
            if (info != null) return info.getApplicationInfo(userId).loadLabel(context.getPackageManager()).toString();
        } catch (Exception ignored) { }
        return pkg;
    }

    private static void syncGuestNotificationLabels(Context context, Map<String, Integer> counts) {
        if (counts == null || counts.isEmpty()) return;
        Map<String, String> names = AppNames.snapshot(context);
        try {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm == null) return;
            for (StatusBarNotification sbn : nm.getActiveNotifications()) {
                if (sbn.getId() == CARRIER_NOTIFICATION_ID) continue;
                Notification original = sbn.getNotification();
                if (original == null || original.extras == null
                        || (original.flags & (Notification.FLAG_FOREGROUND_SERVICE | Notification.FLAG_ONGOING_EVENT)) != 0
                        || Notification.CATEGORY_CALL.equals(original.category)) continue;
                String pkg = original.extras.getString("kongye.guest.pkg");
                if (TextUtils.isEmpty(pkg)) continue;
                int userId = original.extras.getInt("kongye.guest.userId", 0);
                Integer count = counts.get(appKey(pkg, userId));
                if (count == null || count <= 0) continue;
                String text = appLabel(context, names, pkg, userId) + " · " + count + " 条未读消息";
                if (TextUtils.equals(text, original.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))) continue;
                Notification updated = original.clone();
                updated.extras = new Bundle(original.extras);
                updated.extras.putCharSequence(Notification.EXTRA_SUB_TEXT, text);
                updated.flags |= Notification.FLAG_ONLY_ALERT_ONCE;
                nm.notify(sbn.getTag(), sbn.getId(), updated);
            }
        } catch (RuntimeException ignored) { }
    }

    public static void clearNotificationsForApp(Context context, String pkg, int userId) {
        if (context == null || TextUtils.isEmpty(pkg)) return;
        recordDirectBadgeCount(context, pkg, userId, 0);
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                StatusBarNotification[] active = nm.getActiveNotifications();
                if (active != null) {
                    String suffix = "@" + userId;
                    for (StatusBarNotification sbn : active) {
                        if (sbn == null || sbn.getId() == CARRIER_NOTIFICATION_ID) continue;
                        Notification n = sbn.getNotification();
                        if (n != null && ((n.flags & (Notification.FLAG_FOREGROUND_SERVICE | Notification.FLAG_ONGOING_EVENT)) != 0
                                || Notification.CATEGORY_CALL.equals(n.category))) {
                            continue;
                        }
                        String tag = sbn.getTag();
                        boolean matchTag = tag != null && tag.endsWith(suffix)
                                && (tag.equals(pkg + suffix) || tag.startsWith(pkg + ":"));
                        boolean matchExtras = n != null && n.extras != null
                                && pkg.equals(n.extras.getString("kongye.guest.pkg"))
                                && n.extras.getInt("kongye.guest.userId", 0) == userId;
                        if (matchTag || matchExtras) {
                            nm.cancel(tag, sbn.getId());
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        syncLauncherBadge(context, queryActiveCounts(context));
    }
}
