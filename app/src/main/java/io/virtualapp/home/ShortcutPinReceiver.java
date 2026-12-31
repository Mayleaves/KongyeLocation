package io.virtualapp.home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/** An immutable PendingIntent reaches this unexported receiver only after launcher confirmation. */
public final class ShortcutPinReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (DesktopShortcuts.recordPinConfirmation(context, intent)) {
            context.sendBroadcast(new Intent(DesktopShortcuts.CONFIRMATION_ACTION).setPackage(context.getPackageName()));
            Toast.makeText(context, "桌面快捷方式已添加", Toast.LENGTH_SHORT).show();
        }
    }
}
