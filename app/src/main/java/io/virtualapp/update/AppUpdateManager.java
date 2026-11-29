package io.virtualapp.update;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.widget.Toast;

import com.lody.virtual.client.stub.ShadowFileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.virtualapp.BuildConfig;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * GitHub Releases update checker, local APK downloader with live progress,
 * and release history aggregator for KongyeLocation (Mayleaves/KongyeLocation).
 */
public final class AppUpdateManager {

    public static final String REPO_URL = "https://github.com/Mayleaves/KongyeLocation";
    public static final String RELEASES_PAGE_URL = "https://github.com/Mayleaves/KongyeLocation/releases";
    private static final String API_LATEST_URL = "https://api.github.com/repos/Mayleaves/KongyeLocation/releases/latest";
    private static final String API_RELEASES_URL = "https://api.github.com/repos/Mayleaves/KongyeLocation/releases?per_page=50";

    private static final String PREFS = "kongye_update_prefs";
    private static final String KEY_LAST_CHECK_MS = "last_check_ms";
    private static final String KEY_LATEST_VERSION = "latest_version";
    private static final String KEY_LATEST_TAG = "latest_tag";
    private static final String KEY_LATEST_TITLE = "latest_title";
    private static final String KEY_LATEST_BODY = "latest_body";
    private static final String KEY_LATEST_DATE = "latest_date";
    private static final String KEY_LATEST_HTML_URL = "latest_html_url";
    private static final String KEY_LATEST_APK_NAME = "latest_apk_name";
    private static final String KEY_LATEST_APK_URL = "latest_apk_url";
    private static final String KEY_LATEST_APK_SIZE = "latest_apk_size";
    private static final String KEY_PROMPTED_VERSION = "prompted_version";
    private static final String KEY_HISTORY_CACHE_JSON = "history_cache_json";
    private static final String KEY_HISTORY_CACHE_MS = "history_cache_ms";

    private static final long SILENT_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L; // 6 hours
    private static final long HISTORY_CACHE_TTL_MS = 30L * 60L * 1000L; // 30 minutes
    private static final String SHARED_FILES_DIR = "kongye_shared_files";

    private static final ExecutorService IO_POOL = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final OkHttpClient API_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    private static final OkHttpClient DOWNLOAD_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build();

    private AppUpdateManager() {
    }

    public static final class ReleaseInfo {
        public final String tagName;
        public final String versionName;
        public final String title;
        public final String body;
        public final String publishedDate;
        public final String htmlUrl;
        public final String apkName;
        public final String apkUrl;
        public final long apkSizeBytes;
        public final boolean fromGitHub;

        public ReleaseInfo(String tagName, String versionName, String title, String body,
                           String publishedDate, String htmlUrl, String apkName, String apkUrl,
                           long apkSizeBytes, boolean fromGitHub) {
            this.tagName = tagName != null ? tagName : "";
            this.versionName = versionName != null ? versionName : "";
            this.title = title != null ? title : "";
            this.body = body != null ? body : "";
            this.publishedDate = publishedDate != null ? publishedDate : "";
            this.htmlUrl = !TextUtils.isEmpty(htmlUrl) ? htmlUrl : RELEASES_PAGE_URL;
            this.apkName = apkName != null ? apkName : "";
            this.apkUrl = apkUrl != null ? apkUrl : "";
            this.apkSizeBytes = apkSizeBytes;
            this.fromGitHub = fromGitHub;
        }

        public boolean isNewerThanCurrent() {
            return compareVersions(versionName, BuildConfig.VERSION_NAME) > 0;
        }

        public boolean isCurrentVersion() {
            return compareVersions(versionName, BuildConfig.VERSION_NAME) == 0;
        }
    }

    public interface CheckCallback {
        void onResult(ReleaseInfo latest, String errorMessage);
    }

    public interface HistoryCallback {
        void onResult(List<ReleaseInfo> releases, boolean syncedFromGitHub, String errorMessage);
    }

    public interface DownloadListener {
        void onProgress(long downloadedBytes, long totalBytes, int percent, long bytesPerSec);
        void onCompleted(File apkFile);
        void onError(String errorMessage);
        void onCancelled();
    }

    public static final class DownloadHandle {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile Call activeCall;

        void attach(Call call) {
            this.activeCall = call;
            if (cancelled.get() && call != null) {
                call.cancel();
            }
        }

        public void cancel() {
            cancelled.set(true);
            Call c = activeCall;
            if (c != null) {
                c.cancel();
            }
        }

        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    public static String normalizeVersion(String raw) {
        if (raw == null) return "0.0.0";
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1).trim();
        }
        int dash = s.indexOf('-');
        if (dash > 0) {
            s = s.substring(0, dash);
        }
        return s.isEmpty() ? "0.0.0" : s;
    }

    public static int compareVersions(String v1, String v2) {
        String[] p1 = normalizeVersion(v1).split("\\.");
        String[] p2 = normalizeVersion(v2).split("\\.");
        int max = Math.max(p1.length, p2.length);
        for (int i = 0; i < max; i++) {
            int n1 = i < p1.length ? parseIntSafe(p1[i]) : 0;
            int n2 = i < p2.length ? parseIntSafe(p2[i]) : 0;
            if (n1 != n2) return Integer.compare(n1, n2);
        }
        return 0;
    }

    private static int parseIntSafe(String s) {
        if (TextUtils.isEmpty(s)) return 0;
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') digits.append(c);
            else break;
        }
        if (digits.length() == 0) return 0;
        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static boolean hasAvailableUpdate(Context context) {
        ReleaseInfo cached = getCachedLatest(context);
        return cached != null && cached.isNewerThanCurrent();
    }

    public static ReleaseInfo getCachedLatest(Context context) {
        if (context == null) return null;
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String ver = sp.getString(KEY_LATEST_VERSION, "");
        if (TextUtils.isEmpty(ver)) return null;
        return new ReleaseInfo(
                sp.getString(KEY_LATEST_TAG, "v" + ver),
                ver,
                sp.getString(KEY_LATEST_TITLE, "空叶定位 " + ver),
                sp.getString(KEY_LATEST_BODY, ""),
                sp.getString(KEY_LATEST_DATE, ""),
                sp.getString(KEY_LATEST_HTML_URL, RELEASES_PAGE_URL),
                sp.getString(KEY_LATEST_APK_NAME, ""),
                sp.getString(KEY_LATEST_APK_URL, ""),
                sp.getLong(KEY_LATEST_APK_SIZE, 0L),
                true);
    }

    public static boolean shouldAutoPrompt(Context context, ReleaseInfo info) {
        if (context == null || info == null || !info.isNewerThanCurrent()) return false;
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String prompted = sp.getString(KEY_PROMPTED_VERSION, "");
        return !normalizeVersion(info.versionName).equals(prompted);
    }

    public static void markVersionPrompted(Context context, String versionName) {
        if (context == null || TextUtils.isEmpty(versionName)) return;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PROMPTED_VERSION, normalizeVersion(versionName))
                .apply();
    }

    private static void saveCachedLatest(Context context, ReleaseInfo info) {
        if (context == null || info == null) return;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis())
                .putString(KEY_LATEST_VERSION, info.versionName)
                .putString(KEY_LATEST_TAG, info.tagName)
                .putString(KEY_LATEST_TITLE, info.title)
                .putString(KEY_LATEST_BODY, info.body)
                .putString(KEY_LATEST_DATE, info.publishedDate)
                .putString(KEY_LATEST_HTML_URL, info.htmlUrl)
                .putString(KEY_LATEST_APK_NAME, info.apkName)
                .putString(KEY_LATEST_APK_URL, info.apkUrl)
                .putLong(KEY_LATEST_APK_SIZE, info.apkSizeBytes)
                .apply();
    }

    public static void checkSilentlyIfDue(Context context, boolean forceNetwork, CheckCallback callback) {
        if (context == null) return;
        final Context appCtx = context.getApplicationContext();
        SharedPreferences sp = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long last = sp.getLong(KEY_LAST_CHECK_MS, 0L);
        if (!forceNetwork && System.currentTimeMillis() - last < SILENT_CHECK_INTERVAL_MS) {
            ReleaseInfo cached = getCachedLatest(appCtx);
            if (cached != null) {
                if (callback != null) {
                    MAIN.post(() -> callback.onResult(cached, null));
                }
                return;
            }
        }
        checkLatestNow(appCtx, callback);
    }

    public static void checkLatestNow(Context context, CheckCallback callback) {
        final Context appCtx = context.getApplicationContext();
        IO_POOL.execute(() -> {
            try {
                ReleaseInfo latest = fetchLatestReleaseSync();
                if (latest != null) {
                    saveCachedLatest(appCtx, latest);
                }
                if (callback != null) {
                    MAIN.post(() -> callback.onResult(latest, latest != null ? null : "未找到可用发行版"));
                }
            } catch (Throwable e) {
                String msg = friendlyNetworkError(e);
                if (callback != null) {
                    MAIN.post(() -> callback.onResult(null, msg));
                }
            }
        });
    }

    public static void loadReleaseHistory(Context context, HistoryCallback callback) {
        final Context appCtx = context != null ? context.getApplicationContext() : null;
        IO_POOL.execute(() -> {
            List<ReleaseInfo> builtIn = getBuiltInHistory();
            if (appCtx != null) {
                SharedPreferences sp = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                long cachedAt = sp.getLong(KEY_HISTORY_CACHE_MS, 0L);
                String cachedRaw = sp.getString(KEY_HISTORY_CACHE_JSON, "");
                if (!TextUtils.isEmpty(cachedRaw) && System.currentTimeMillis() - cachedAt < HISTORY_CACHE_TTL_MS) {
                    List<ReleaseInfo> cachedRemote = parseReleasesArray(cachedRaw);
                    if (!cachedRemote.isEmpty()) {
                        List<ReleaseInfo> merged = mergeReleaseLists(cachedRemote, builtIn);
                        if (callback != null) {
                            MAIN.post(() -> callback.onResult(merged, true, null));
                        }
                        return;
                    }
                }
            }
            try {
                String rawJson = fetchAllReleasesRawJson();
                List<ReleaseInfo> remote = parseReleasesArray(rawJson);
                if (appCtx != null && !remote.isEmpty()) {
                    appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .edit()
                            .putString(KEY_HISTORY_CACHE_JSON, rawJson)
                            .putLong(KEY_HISTORY_CACHE_MS, System.currentTimeMillis())
                            .apply();
                }
                List<ReleaseInfo> merged = mergeReleaseLists(remote, builtIn);
                if (callback != null) {
                    MAIN.post(() -> callback.onResult(merged, true, null));
                }
            } catch (Throwable e) {
                // Fallback to cached remote releases if available, merged with built-in history
                List<ReleaseInfo> cachedRemote = Collections.emptyList();
                if (appCtx != null) {
                    String stale = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .getString(KEY_HISTORY_CACHE_JSON, "");
                    if (!TextUtils.isEmpty(stale)) {
                        cachedRemote = parseReleasesArray(stale);
                    }
                }
                final List<ReleaseInfo> merged = mergeReleaseLists(cachedRemote, builtIn);
                final boolean hasCached = !cachedRemote.isEmpty();
                final String msg = friendlyNetworkError(e);
                if (callback != null) {
                    MAIN.post(() -> callback.onResult(merged, hasCached, msg));
                }
            }
        });
    }

    private static ReleaseInfo fetchLatestReleaseSync() throws Exception {
        Request req = new Request.Builder()
                .url(API_LATEST_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "KongyeLocation/" + BuildConfig.VERSION_NAME)
                .build();
        try (Response resp = API_CLIENT.newCall(req).execute()) {
            if (resp.code() == 403 || resp.code() == 429) {
                // GitHub REST API anonymous rate limit hit -> seamlessly fallback to web redirect (no API quota!)
                ReleaseInfo webFallback = fetchLatestViaWebRedirect();
                if (webFallback != null) return webFallback;
            }
            if (resp.code() == 404) {
                List<ReleaseInfo> list = parseReleasesArray(fetchAllReleasesRawJson());
                return list.isEmpty() ? null : list.get(0);
            }
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new IOException("HTTP " + resp.code());
            }
            JSONObject obj = new JSONObject(resp.body().string());
            return parseReleaseJson(obj);
        }
    }

    private static ReleaseInfo fetchLatestViaWebRedirect() {
        try {
            Request req = new Request.Builder()
                    .url(RELEASES_PAGE_URL + "/latest")
                    .header("User-Agent", "Mozilla/5.0 (Android) KongyeLocation/" + BuildConfig.VERSION_NAME)
                    .build();
            try (Response resp = API_CLIENT.newCall(req).execute()) {
                String finalUrl = resp.request().url().toString();
                int tagIdx = finalUrl.indexOf("/releases/tag/");
                if (tagIdx < 0) return null;
                String tag = finalUrl.substring(tagIdx + "/releases/tag/".length());
                int q = tag.indexOf('?');
                if (q > 0) tag = tag.substring(0, q);
                tag = tag.trim();
                if (tag.isEmpty()) return null;
                String ver = normalizeVersion(tag);
                String apkName = "KongyeLocation-" + ver + ".apk";
                String apkUrl = REPO_URL + "/releases/download/" + tag + "/" + apkName;
                return new ReleaseInfo(
                        tag, ver, "空叶定位 " + ver,
                        "检测到新版本 " + tag + "，点击下方按钮即可直接下载安装。",
                        "", finalUrl, apkName, apkUrl, 0L, true);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String fetchAllReleasesRawJson() throws Exception {
        Request req = new Request.Builder()
                .url(API_RELEASES_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "KongyeLocation/" + BuildConfig.VERSION_NAME)
                .build();
        try (Response resp = API_CLIENT.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new IOException("HTTP " + resp.code());
            }
            return resp.body().string();
        }
    }

    private static List<ReleaseInfo> parseReleasesArray(String rawJson) {
        List<ReleaseInfo> out = new ArrayList<>();
        if (TextUtils.isEmpty(rawJson)) return out;
        try {
            JSONArray arr = new JSONArray(rawJson);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null || obj.optBoolean("draft", false)) continue;
                ReleaseInfo info = parseReleaseJson(obj);
                if (info != null) out.add(info);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static ReleaseInfo parseReleaseJson(JSONObject obj) {
        if (obj == null) return null;
        String tag = obj.optString("tag_name", "");
        String ver = normalizeVersion(tag);
        String name = obj.optString("name", "");
        if (TextUtils.isEmpty(name)) name = "空叶定位 " + ver;
        String body = cleanReleaseMarkdown(obj.optString("body", ""));
        String published = formatIsoDate(obj.optString("published_at", ""));
        String htmlUrl = obj.optString("html_url", RELEASES_PAGE_URL);

        String apkName = "";
        String apkUrl = "";
        long apkSize = 0L;
        JSONArray assets = obj.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a == null) continue;
                String an = a.optString("name", "");
                String url = a.optString("browser_download_url", "");
                if (an.toLowerCase(Locale.US).endsWith(".apk") && !TextUtils.isEmpty(url)) {
                    apkName = an;
                    apkUrl = url;
                    apkSize = a.optLong("size", 0L);
                    break;
                }
            }
        }
        return new ReleaseInfo(tag, ver, name, body, published, htmlUrl, apkName, apkUrl, apkSize, true);
    }

    private static List<ReleaseInfo> mergeReleaseLists(List<ReleaseInfo> remote, List<ReleaseInfo> builtIn) {
        Map<String, ReleaseInfo> byVer = new LinkedHashMap<>();
        if (remote != null) {
            for (ReleaseInfo r : remote) {
                byVer.put(normalizeVersion(r.versionName), r);
            }
        }
        if (builtIn != null) {
            for (ReleaseInfo local : builtIn) {
                String k = normalizeVersion(local.versionName);
                if (!byVer.containsKey(k)) {
                    byVer.put(k, local);
                }
            }
        }
        List<ReleaseInfo> sorted = new ArrayList<>(byVer.values());
        sorted.sort((a, b) -> compareVersions(b.versionName, a.versionName));
        return sorted;
    }

    public static List<ReleaseInfo> getBuiltInHistory() {
        List<ReleaseInfo> list = new ArrayList<>();
        list.add(new ReleaseInfo(
                "v0.9.22", "0.9.22", "空叶定位 0.9.22",
                "• 修复云闪付首页城市未跟随所选位置的问题，补全城市与行政区划信息\n"
                        + "• 云闪付更换位置后重新加载定位，保留账号及应用数据",
                "2026-11-29", REPO_URL + "/releases/tag/v0.9.22", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.21", "0.9.21", "空叶定位 0.9.21",
                "• 修正空间内应用沿用宿主网络策略的问题，按各应用原始配置处理网络请求",
                "2026-11-29", REPO_URL + "/releases/tag/v0.9.21", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.20", "0.9.20", "空叶定位 0.9.20",
                "• 地图展开/收起候选文字字号与搜索结果标题保持一致",
                "2026-11-29", REPO_URL + "/releases/tag/v0.9.20", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.19", "0.9.19", "空叶定位 0.9.19",
                "• 地图候选切换恢复简洁文字样式，在原布局上微调字号与文字对比度\n"
                        + "• 保留小型方向图标，并随展开/收起轻转切换",
                "2026-11-29", REPO_URL + "/releases/tag/v0.9.19", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.18", "0.9.18", "空叶定位 0.9.18",
                "• 地图候选切换改为醒目按钮，展开入口使用实色，收起状态使用浅底描边\n"
                        + "• 放大文字与方向图标，适配亮色、暗色及无障碍状态提示",
                "2026-11-29", REPO_URL + "/releases/tag/v0.9.18", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.17", "0.9.17", "空叶定位 0.9.17",
                "• 清理遗留的诊断测试通知，普通自检不发送消息提醒\n"
                        + "• 专门的通知转发测试明确标注测试内容，并在15秒后自动清除",
                "2026-11-29", REPO_URL + "/releases/tag/v0.9.17", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.16", "0.9.16", "空叶定位 0.9.16",
                "• 展开的地图候选区按实际行高完整展示前三条，其余结果可滚动查看\n"
                        + "• 适配 Android 17 服务绑定令牌和空间内服务生命周期调用",
                "2026-11-29", REPO_URL + "/releases/tag/v0.9.16", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.15", "0.9.15", "空叶定位 0.9.15",
                "• 地图搜索候选默认折叠，点击整行可展开；选择地点后自动收起，为地图留出更多空间\n"
                        + "• 修正 Android 17 空间内应用的目标版本兼容性规则与系统回调身份映射",
                "2026-11-29", REPO_URL + "/releases/tag/v0.9.15", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.14", "0.9.14", "空叶定位 0.9.14",
                "• 检查更新弹窗中的「GitHub」按钮改为「更新历史」，点击后打开应用内更新历史页面",
                "2026-11-29", REPO_URL + "/releases/tag/v0.9.14", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.13", "0.9.13", "空叶定位 0.9.13",
                "• 优化地图搜索按钮加载态：搜索中展示白色圆形转圈加载动画，替代易混淆的「…」\n"
                        + "• 检查更新与更新历史新增 30 分钟本地缓存与网页重定向兜底，避免 GitHub API 匿名限流提示",
                "2026-11-28", REPO_URL + "/releases/tag/v0.9.13", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.12", "0.9.12", "空叶定位 0.9.12",
                "• 优化中文地点检索与排序：接入实时中文联想补全，完整匹配优先于局部词匹配\n"
                        + "• 修复地图搜索框中文字符底部轻微裁切问题\n"
                        + "• 统一设置页右侧状态文字配色、精简更新历史顶栏与无底色 GitHub 图标\n"
                        + "• 清理旧版残留默认收藏地址",
                "2026-11-28", REPO_URL + "/releases/tag/v0.9.12", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.11", "0.9.11", "空叶定位 0.9.11",
                "• 极简重构设置界面：分组圆角卡片 + 顶部三段式日夜切换器 + 极简线性图标，视觉更清爽统一\n"
                        + "• 全站 GitHub 入口升级为矢量 Octocat 图标标识",
                "2026-11-28", REPO_URL + "/releases/tag/v0.9.11", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.10", "0.9.10", "空叶定位 0.9.10",
                "• 「更新历史」升级为独立全屏页面，顶部固定搜索栏与 GitHub 入口，底部固定分页翻页条\n"
                        + "• 本地备份与 WebDAV 云备份支持删除备份文件与清除云端配置",
                "2026-11-28", REPO_URL + "/releases/tag/v0.9.10", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.9", "0.9.9", "空叶定位 0.9.9",
                "• 本地备份新增已导出记录管理与删除按钮（支持直接删除记录文件或选文件删除）\n"
                        + "• WebDAV 云备份新增「删除云端备份」与「清除云端配置」按钮（带二次确认）\n"
                        + "• 更新历史支持关键词实时检索与分页翻页浏览",
                "2026-11-28", REPO_URL + "/releases/tag/v0.9.9", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.8", "0.9.8", "空叶定位 0.9.8",
                "• 设置页新增「检查更新」弹窗与本地进度条下载安装\n"
                        + "• 自动检测 GitHub 新版本并在首页设置按钮与设置页提示\n"
                        + "• 新增「更新历史」页面，集成 GitHub 仓库与发行版记录",
                "2026-11-28", REPO_URL + "/releases/tag/v0.9.8", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.7", "0.9.7", "空叶定位 0.9.7",
                "• 恢复从容完整的「推开任意门」开屏动画并与后台加载联动\n"
                        + "• 冷启动全面异步化，消除启动过渡图、错色闪屏与空状态闪烁\n"
                        + "• 统一多开分身命名（分身1、分身2…）与日夜切换零闪烁",
                "2026-11-27", REPO_URL + "/releases/tag/v0.9.7", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.3", "0.9.3", "空叶定位 0.9.3",
                "• 补齐原生 libc 文件 IO 重定向 Hook（open / openat / fopen / opendir / faccessat / statx）\n"
                        + "• 修复目录路径匹配边界问题，完善容器内图片缓存、文件下载与外部文档预览体验",
                "2026-11-27", RELEASES_PAGE_URL, "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.9.0", "0.9.0", "空叶定位 0.9.0",
                "• 新增暗色、纯白亮色（#FFFFFF）与跟随系统三档主题及动态桌面图标\n"
                        + "• 新增本地 SAF JSON 备份恢复与 WebDAV 云备份同步\n"
                        + "• 增强通知消息提醒与双重未读红点同步",
                "2026-11-27", RELEASES_PAGE_URL, "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.8.2", "0.8.2", "空叶定位 0.8.2",
                "• 启用星芒折角针自适应桌面图标与高德暗黑暮色地图滤镜\n"
                        + "• 全应用从首页、设置到地图选点页视觉风格统一",
                "2026-11-27", RELEASES_PAGE_URL, "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.8.0", "0.8.0", "空叶定位 0.8.0",
                "• 新增几何雅宋「空叶定位」字标与首页任意门灵动微动画\n"
                        + "• 高德标准图 / 卫星图 / 清新图三图层秒切与无级缩放",
                "2026-11-27", RELEASES_PAGE_URL, "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.7.0", "0.7.0", "空叶定位 0.7.0",
                "• 「任意门 × 时空穿越」120fps 3D 透视开屏动画\n"
                        + "• 支持双指连续浮点缩放、惯性滑动与中文模糊地名检索",
                "2026-11-27", RELEASES_PAGE_URL, "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.5.0", "0.5.0", "空叶定位 0.5.0",
                "• 彻底消除无消息时的后台常驻通知与假红点\n"
                        + "• 新增极简设置页、电池白名单引导与一键清理后台",
                "2026-11-26", RELEASES_PAGE_URL, "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.4.0", "0.4.0", "空叶定位 0.4.0",
                "• 适配 Split APK 分包应用导入与本地 APK 文件直导\n"
                        + "• 实现空间内应用通知实时提醒与未读数字角标",
                "2026-11-26", RELEASES_PAGE_URL, "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v0.3.0", "0.3.0", "空叶定位 0.3.0",
                "• 正式启用「空叶定位」多应用独立虚拟定位桌面\n"
                        + "• 支持多应用独立坐标、常用地址收藏夹与 GCJ-02 / WGS-84 精准对齐",
                "2026-11-26", RELEASES_PAGE_URL, "", "", 0L, false));
        return list;
    }

    public static File getLocalApkFile(Context context, ReleaseInfo info) {
        File dir = new File(context.getCacheDir(), SHARED_FILES_DIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        String safeVer = normalizeVersion(info != null ? info.versionName : "latest")
                .replaceAll("[^0-9A-Za-z._-]", "_");
        return new File(dir, "KongyeLocation-update-" + safeVer + ".apk");
    }

    public static DownloadHandle downloadApk(Context context, ReleaseInfo info, DownloadListener listener) {
        final DownloadHandle handle = new DownloadHandle();
        final Context appCtx = context.getApplicationContext();

        IO_POOL.execute(() -> {
            if (info == null || TextUtils.isEmpty(info.apkUrl)) {
                if (listener != null) {
                    MAIN.post(() -> listener.onError("该版本未附带可直接下载的 APK 文件"));
                }
                return;
            }
            File targetFile = getLocalApkFile(appCtx, info);
            if (targetFile.exists() && info.apkSizeBytes > 0L && targetFile.length() == info.apkSizeBytes) {
                if (listener != null) {
                    MAIN.post(() -> {
                        listener.onProgress(info.apkSizeBytes, info.apkSizeBytes, 100, 0L);
                        listener.onCompleted(targetFile);
                    });
                }
                return;
            }

            File partFile = new File(targetFile.getParentFile(), targetFile.getName() + ".part");
            //noinspection ResultOfMethodCallIgnored
            partFile.delete();

            Request req = new Request.Builder()
                    .url(info.apkUrl)
                    .header("User-Agent", "KongyeLocation/" + BuildConfig.VERSION_NAME)
                    .build();
            Call call = DOWNLOAD_CLIENT.newCall(req);
            handle.attach(call);

            try (Response resp = call.execute()) {
                if (!resp.isSuccessful() || resp.body() == null) {
                    throw new IOException("下载响应异常 (HTTP " + resp.code() + ")");
                }
                ResponseBody body = resp.body();
                long total = body.contentLength();
                if (total <= 0L && info.apkSizeBytes > 0L) {
                    total = info.apkSizeBytes;
                }

                byte[] buf = new byte[16 * 1024];
                long downloaded = 0L;
                long lastEmitMs = 0L;
                long speedSampleMs = SystemClock.uptimeMillis();
                long speedSampleBytes = 0L;
                long lastSpeed = 0L;

                try (InputStream in = body.byteStream();
                     FileOutputStream out = new FileOutputStream(partFile)) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (handle.isCancelled()) {
                            throw new CancelledException();
                        }
                        out.write(buf, 0, n);
                        downloaded += n;

                        long now = SystemClock.uptimeMillis();
                        long dtSpeed = now - speedSampleMs;
                        if (dtSpeed >= 450L) {
                            lastSpeed = Math.max(0L, (downloaded - speedSampleBytes) * 1000L / dtSpeed);
                            speedSampleMs = now;
                            speedSampleBytes = downloaded;
                        }
                        if (now - lastEmitMs >= 80L || (total > 0L && downloaded >= total)) {
                            lastEmitMs = now;
                            final long dSnap = downloaded;
                            final long tSnap = total;
                            final int pct = tSnap > 0L ? (int) Math.min(100L, (dSnap * 100L) / tSnap) : -1;
                            final long spdSnap = lastSpeed;
                            if (listener != null) {
                                MAIN.post(() -> listener.onProgress(dSnap, tSnap, pct, spdSnap));
                            }
                        }
                    }
                    out.flush();
                }

                if (handle.isCancelled()) {
                    //noinspection ResultOfMethodCallIgnored
                    partFile.delete();
                    if (listener != null) MAIN.post(listener::onCancelled);
                    return;
                }

                if (targetFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    targetFile.delete();
                }
                if (!partFile.renameTo(targetFile)) {
                    throw new IOException("保存本地安装包失败");
                }

                final long finalLen = targetFile.length();
                if (listener != null) {
                    MAIN.post(() -> {
                        listener.onProgress(finalLen, finalLen, 100, 0L);
                        listener.onCompleted(targetFile);
                    });
                }
            } catch (CancelledException ce) {
                //noinspection ResultOfMethodCallIgnored
                partFile.delete();
                if (listener != null) MAIN.post(listener::onCancelled);
            } catch (Throwable e) {
                //noinspection ResultOfMethodCallIgnored
                partFile.delete();
                if (handle.isCancelled()) {
                    if (listener != null) MAIN.post(listener::onCancelled);
                } else if (listener != null) {
                    String msg = friendlyNetworkError(e);
                    MAIN.post(() -> listener.onError(msg));
                }
            }
        });

        return handle;
    }

    public static boolean installDownloadedApk(Activity activity, File apkFile) {
        if (activity == null || apkFile == null || !apkFile.exists()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity, "请先允许「空叶定位」安装更新包，再点击立即安装", Toast.LENGTH_LONG).show();
            try {
                Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(perm);
            } catch (Throwable ignored) {
            }
            return false;
        }
        try {
            Uri contentUri = Uri.parse("content://" + ShadowFileProvider.authority(activity) + "/" + apkFile.getName());
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(contentUri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(install);
            return true;
        } catch (Throwable e) {
            Toast.makeText(activity, "无法调起系统安装器：" + e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    public static void openUrl(Context context, String url) {
        if (context == null || TextUtils.isEmpty(url)) return;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } catch (Throwable e) {
            Toast.makeText(context, "未找到可用浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    public static String formatBytes(long bytes) {
        if (bytes <= 0L) return "0 B";
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String formatIsoDate(String iso) {
        if (TextUtils.isEmpty(iso)) return "";
        return iso.length() >= 10 ? iso.substring(0, 10) : iso;
    }

    private static String cleanReleaseMarkdown(String raw) {
        if (TextUtils.isEmpty(raw)) return "常规优化与体验改进。";
        String[] lines = raw.replace("\r\n", "\n").split("\n");
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("## ") || t.startsWith("# ")) {
                continue;
            }
            if (t.startsWith("- ") || t.startsWith("* ")) {
                t = "• " + t.substring(2).trim();
            }
            if (sb.length() > 0) sb.append('\n');
            sb.append(t);
        }
        return sb.length() > 0 ? sb.toString() : raw.trim();
    }

    private static String friendlyNetworkError(Throwable e) {
        String raw = e != null && e.getMessage() != null ? e.getMessage() : "";
        if (raw.contains("HTTP 403")) return "GitHub API 访问受限，请稍后重试或前往网页查看";
        if (raw.contains("Unable to resolve host") || raw.contains("timeout") || raw.contains("timed out")) {
            return "连接 GitHub 超时，请检查网络后重试";
        }
        return TextUtils.isEmpty(raw) ? "网络请求失败，请稍后重试" : ("请求失败：" + raw);
    }

    private static final class CancelledException extends IOException {
    }
}
