package com.kongye.sandboxprobe;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telephony.CellInfo;
import android.telephony.TelephonyManager;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.List;
import java.util.Locale;

/**
 * Container-internal read-only location & environment verification probe.
 * Reads standard Android LocationManager (GPS / Network / Fused / getCurrentLocation / Listener)
 * inside the sandbox without injecting or modifying any system mock setting.
 */
public final class ProbeActivity extends Activity {

    private TextView gpsText;
    private TextView netText;
    private TextView fusedText;
    private TextView currentText;
    private TextView streamText;
    private TextView envText;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationManager manager;
    private String lastStreamUpdate = "等待实时回调…";
    private String currentApiResult = "等待单次定位请求…";
    private int callbackCount = 0;
    private String storageResult = "尚未检查";
    private String wifiResult = "尚未检查";
    private String cellResult = "尚未检查";
    private String cellCallbackResult = "等待回调";
    private String networkPolicyResult = "尚未检查";

    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            render();
            handler.postDelayed(this, 1200);
        }
    };

    private final LocationListener listener = new LocationListener() {
        @Override
        public void onLocationChanged(Location l) {
            callbackCount++;
            lastStreamUpdate = "第 " + callbackCount + " 次回调 · " + describe(l);
            render();
        }
        @Override public void onProviderEnabled(String p) {}
        @Override public void onProviderDisabled(String p) {}
        @Override public void onStatusChanged(String p, int s, Bundle e) {}
    };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().setStatusBarColor(0xFFFAFAFB);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFFAFAFB);

        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }

        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(18), dp(18), dp(24));
        scroll.addView(page, new LinearLayout.LayoutParams(-1, -2));

        TextView title = new TextView(this);
        title.setText("空叶定位自检");
        title.setTextSize(22);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(0xFF18181B);
        page.addView(title);

        TextView sub = new TextView(this);
        sub.setText("KongyeLocation · 实时验证空间内定位与隔离输出");
        sub.setTextSize(12);
        sub.setTextColor(0xFF71717A);
        addMargin(page, sub, 4);

        LinearLayout locCard = makeCard();
        addMargin(page, locCard, 14);
        locCard.addView(sectionLabel("实时定位输出（WGS-84）"));
        gpsText = bodyLabel();
        addMargin(locCard, gpsText, 8);
        netText = bodyLabel();
        addMargin(locCard, netText, 6);
        fusedText = bodyLabel();
        addMargin(locCard, fusedText, 6);
        currentText = bodyLabel();
        addMargin(locCard, currentText, 8);
        streamText = bodyLabel();
        streamText.setTextColor(0xFFE11D48);
        streamText.setTypeface(null, Typeface.BOLD);
        addMargin(locCard, streamText, 8);

        LinearLayout envCard = makeCard();
        addMargin(page, envCard, 12);
        envCard.addView(sectionLabel("基站 / Wi-Fi / 存储隔离回归"));
        envText = bodyLabel();
        addMargin(envCard, envText, 8);

        EditText keyboard = new EditText(this);
        keyboard.setId(0x01010001);
        keyboard.setHint("容器内输入法唤起测试");
        keyboard.setSingleLine(true);
        keyboard.setInputType(InputType.TYPE_CLASS_NUMBER);
        keyboard.setPadding(dp(12), dp(10), dp(12), dp(10));
        keyboard.setBackground(roundRect(Color.WHITE, 0xFFD9E5DF, dp(12)));
        addMargin(page, keyboard, 12);

        Button webTest = actionButton("测试公开网页 WebView 联网", false);
        webTest.setOnClickListener(v -> startActivity(new Intent(this, WebProbeActivity.class)));
        addMargin(page, webTest, 10);

        Button windowTest = actionButton("测试窗口事务兼容", false);
        windowTest.setOnClickListener(v -> startActivity(new Intent(this, WindowProbeActivity.class)));
        addMargin(page, windowTest, 8);
        Button serviceTest = actionButton("测试服务绑定生命周期", false);
        serviceTest.setOnClickListener(v -> startActivity(new Intent(this, ServiceProbeActivity.class)));
        addMargin(page, serviceTest, 8);

        setContentView(root);

        runEnvironmentChecks();
        startLocationReads();
        if (getIntent() != null && getIntent().getBooleanExtra("post_test_notification", false)) {
            getIntent().removeExtra("post_test_notification");
            postGuestTestNotification();
        }
        if (getIntent() != null && getIntent().hasExtra("test_badge_count")) {
            int count = Math.max(0, getIntent().getIntExtra("test_badge_count", 0));
            getIntent().removeExtra("test_badge_count");
            Intent badge = new Intent("android.intent.action.BADGE_COUNT_UPDATE");
            badge.putExtra("badge_count_package_name", getPackageName());
            badge.putExtra("badge_count_class_name", getClass().getName());
            badge.putExtra("badge_count", count);
            sendBroadcast(badge);
            android.util.Log.i("KongyeBadgeProbe", "GUEST_BADGE_REPORTED=" + count);
        }
    }

    private void postGuestTestNotification() {
        try {
            android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
            if (nm == null) return;
            String chId = "probe_msg";
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        chId, "消息通知", android.app.NotificationManager.IMPORTANCE_HIGH);
                ch.setShowBadge(true);
                nm.createNotificationChannel(ch);
            }
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(this, chId)
                    : new android.app.Notification.Builder(this);
            b.setSmallIcon(android.R.drawable.sym_def_app_icon)
                    .setContentTitle("空叶定位 · 通知转发测试")
                    .setContentText("这是一条测试通知，15秒后自动清除")
                    .setTimeoutAfter(15000)
                    .setNumber(1)
                    .setAutoCancel(true);
            nm.notify("chat", 1001, b.build());
            android.util.Log.i("KongyeProbe", "GUEST_NOTIFICATION_POSTED=OK");
        } catch (Throwable t) {
            android.util.Log.e("KongyeProbe", "GUEST_NOTIFICATION_FAILED", t);
        }
    }

    private void runEnvironmentChecks() {
        try {
            android.security.NetworkSecurityPolicy policy = android.security.NetworkSecurityPolicy.getInstance();
            boolean base = policy.isCleartextTrafficPermitted();
            boolean allowed = policy.isCleartextTrafficPermitted("example.com");
            boolean subdomain = policy.isCleartextTrafficPermitted("www.example.com");
            boolean blocked = policy.isCleartextTrafficPermitted("blocked.invalid");
            boolean hostOnly = policy.isCleartextTrafficPermitted("is.autonavi.com");
            networkPolicyResult = !base && allowed && subdomain && !blocked && !hostOnly ? "PASS" : "FAIL";
            android.util.Log.i("KongyeNetworkProbe", networkPolicyResult + " base=" + base
                    + " allowed=" + allowed + " subdomain=" + subdomain + " blocked=" + blocked
                    + " hostOnly=" + hostOnly);
        } catch (RuntimeException error) {
            networkPolicyResult = error.getClass().getSimpleName();
        }
        try {
            File parent = new File("/storage/emulated/0/Android/data/" + getPackageName() + "/files/container-test");
            File source = new File(parent, "temporary-source");
            File destination = new File(parent, "temporary-destination");
            boolean created = source.mkdirs();
            boolean renamed = created && source.renameTo(destination);
            boolean removed = renamed && destination.delete();
            storageResult = created && renamed && removed
                    ? "PASS (mkdir / rename / rmdir)"
                    : "FAIL (create=" + created + ", rename=" + renamed + ", remove=" + removed + ")";
        } catch (RuntimeException e) {
            storageResult = e.getClass().getSimpleName();
        }

        manager = getSystemService(LocationManager.class);
        try {
            WifiManager wifi = getSystemService(WifiManager.class);
            List<ScanResult> scans = wifi.getScanResults();
            WifiInfo conn = wifi.getConnectionInfo();
            String bssid = conn != null ? conn.getBSSID() : "null";
            String mac = conn != null ? conn.getMacAddress() : "null";
            wifiResult = "扫描数=" + (scans == null ? "null" : scans.size()) + ", BSSID=" + bssid + ", MAC=" + mac;
        } catch (RuntimeException e) {
            wifiResult = e.getClass().getSimpleName();
        }

        try {
            TelephonyManager radio = getSystemService(TelephonyManager.class);
            List<CellInfo> cells = radio.getAllCellInfo();
            cellResult = "数量=" + (cells == null ? "null" : cells.size())
                    + ", 邻区=" + (radio.getCellLocation() == null ? "已隔离(null)" : "存在");
            if (Build.VERSION.SDK_INT >= 29) {
                radio.requestCellInfoUpdate(getMainExecutor(), new TelephonyManager.CellInfoCallback() {
                    @Override
                    public void onCellInfo(List<CellInfo> list) {
                        cellCallbackResult = "数量=" + (list == null ? "null" : list.size());
                    }
                    @Override
                    public void onError(int code, Throwable error) {
                        cellCallbackResult = "错误=" + code;
                    }
                });
            }
        } catch (RuntimeException e) {
            cellResult = e.getClass().getSimpleName();
        }
    }

    private void startLocationReads() {
        if (manager == null) return;
        try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, listener);
        } catch (RuntimeException e) {
            lastStreamUpdate = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                manager.getCurrentLocation(
                        LocationManager.GPS_PROVIDER,
                        null,
                        getMainExecutor(),
                        loc -> {
                            currentApiResult = describe(loc);
                            render();
                        });
            } catch (RuntimeException e) {
                currentApiResult = e.getClass().getSimpleName();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startLocationReads();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refreshTask);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refreshTask);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try {
            if (manager != null) manager.removeUpdates(listener);
        } catch (RuntimeException ignored) {
        }
        super.onDestroy();
    }

    private void render() {
        gpsText.setText("GPS 最近位置：" + safeLast("gps"));
        netText.setText("Network 最近位置：" + safeLast("network"));
        fusedText.setText("Fused 最近位置：" + safeLast("fused"));
        currentText.setText("getCurrentLocation：" + currentApiResult);
        streamText.setText("持续监听回调：" + lastStreamUpdate);
        envText.setText("Android SDK：" + Build.VERSION.SDK_INT + "\n应用独立网络策略：" + networkPolicyResult
                + "\n存储隔离回归：" + storageResult
                + "\nWi-Fi 状态：" + wifiResult
                + "\n基站同步查询：" + cellResult
                + "\n基站异步回调：" + cellCallbackResult);

        String report = "GPS=" + safeLast("gps") + " | NET=" + safeLast("network")
                + " | FUSED=" + safeLast("fused") + " | CUR=" + currentApiResult
                + " | STREAM=" + lastStreamUpdate + " | WIFI=" + wifiResult + " | CELL=" + cellResult;
        android.util.Log.i("KongyeProbe", report);
    }

    private String safeLast(String provider) {
        if (manager == null) return "无服务";
        try {
            return describe(manager.getLastKnownLocation(provider));
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    @SuppressWarnings("deprecation")
    private static String describe(Location l) {
        if (l == null) return "无位置";
        double age = (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1e9;
        return String.format(Locale.US, "%.6f, %.6f (provider=%s, mock=%s, age=%.1fs)",
                l.getLatitude(), l.getLongitude(), l.getProvider(), l.isFromMockProvider(), age);
    }

    private LinearLayout makeCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(15), dp(14), dp(15), dp(14));
        c.setBackground(roundRect(Color.WHITE, 0xFFDCE7E1, dp(16)));
        return c;
    }

    private TextView sectionLabel(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(14);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(0xFF142B26);
        return tv;
    }

    private TextView bodyLabel() {
        TextView tv = new TextView(this);
        tv.setTextSize(13);
        tv.setTextColor(0xFF28433C);
        tv.setLineSpacing(dp(2.5f), 1f);
        return tv;
    }

    private Button actionButton(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(primary ? Color.WHITE : 0xFFE11D48);
        b.setBackground(roundRect(primary ? 0xFFE11D48 : Color.WHITE, primary ? 0 : 0xFFF0ECEE, dp(12)));
        return b;
    }

    private void addMargin(LinearLayout p, View v, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topDp);
        p.addView(v, lp);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundRect(int fill, int stroke, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (stroke != 0) d.setStroke(Math.max(1, dp(1)), stroke);
        return d;
    }
}
