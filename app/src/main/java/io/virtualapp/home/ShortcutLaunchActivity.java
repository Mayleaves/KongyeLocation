package io.virtualapp.home;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import com.lody.virtual.client.core.VirtualCore;

/** Export only a package/user route, never an arbitrary caller-supplied activity or Intent. */
public final class ShortcutLaunchActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent request = getIntent();
        try {
            String packageName = request != null ? request.getStringExtra(DesktopShortcuts.EXTRA_PACKAGE) : null;
            int userId = request != null ? request.getIntExtra(DesktopShortcuts.EXTRA_USER, -1) : -1;
            CloneNameStore.key(packageName, userId);
            if (!VirtualCore.get().isStartup()) {
                Toast.makeText(this, "引擎未就绪，请先打开空叶定位", Toast.LENGTH_SHORT).show();
            } else if (!LoadingActivity.launchFromDesktop(this, packageName, userId, null)) {
                Toast.makeText(this, "无法打开这个分身，请在空叶定位中重试", Toast.LENGTH_SHORT).show();
            }
        } catch (RuntimeException error) {
            Toast.makeText(this, "快捷方式无效，请在空叶定位中重新添加", Toast.LENGTH_SHORT).show();
        } finally {
            finish();
        }
    }
}
