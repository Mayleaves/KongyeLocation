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
import java.util.concurrent.atomic.AtomicReference;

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
    private static final String KEY_LAST_ATTEMPT_MS = "last_attempt_ms";
    private static final String KEY_ANNOUNCEMENT_VERSION = "announcement_version";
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

    private static final long CHECK_TIMEOUT_MS = 30_000L;
    private static final long HISTORY_CACHE_TTL_MS = 30L * 60L * 1000L; // 30 minutes
    private static final String SHARED_FILES_DIR = "kongye_shared_files";

    private static final ExecutorService IO_POOL = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService CHECK_POOL = Executors.newFixedThreadPool(2);

    private static final OkHttpClient API_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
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
            return UpdatePolicy.status(BuildConfig.VERSION_NAME, versionName) == UpdatePolicy.Status.AVAILABLE;
        }

        public boolean isCurrentVersion() {
            return UpdatePolicy.status(BuildConfig.VERSION_NAME, versionName) == UpdatePolicy.Status.CURRENT;
        }
    }

    public interface CheckCallback {
        void onResult(ReleaseInfo latest, String errorMessage);
    }

    /** Clears its callback on cancellation so a network wait cannot retain a closed Activity. */
    public static final class CheckHandle {
        private final AtomicReference<CheckCallback> callback;
        private final AtomicBoolean finished = new AtomicBoolean();
        private volatile Call activeCall;
        private final Runnable timeout = () -> {
            Call call = activeCall;
            if (call != null) call.cancel();
            complete(null, "检查更新超时，请检查网络后重试");
        };

        CheckHandle(CheckCallback callback) {
            this.callback = new AtomicReference<>(callback);
        }

        void begin() { MAIN.postDelayed(timeout, CHECK_TIMEOUT_MS); }

        void attach(Call call) throws IOException {
            activeCall = call;
            if (finished.get()) {
                call.cancel();
                throw new IOException("Update check cancelled");
            }
        }

        boolean isFinished() { return finished.get(); }

        void complete(ReleaseInfo release, String error) {
            if (!finished.compareAndSet(false, true)) return;
            MAIN.removeCallbacks(timeout);
            activeCall = null;
            MAIN.post(() -> {
                CheckCallback listener = callback.getAndSet(null);
                if (listener != null) listener.onResult(release, error);
            });
        }

        public void cancel() {
            finished.set(true);
            callback.set(null);
            MAIN.removeCallbacks(timeout);
            Call call = activeCall;
            activeCall = null;
            if (call != null) call.cancel();
        }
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
        return UpdatePolicy.normalizeVersion(raw);
    }

    public static int compareVersions(String v1, String v2) {
        return UpdatePolicy.compareVersions(v1, v2);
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

    public static CheckHandle checkSilentlyIfDue(Context context, boolean forceNetwork, CheckCallback callback) {
        if (context == null) {
            CheckHandle handle = new CheckHandle(callback);
            handle.cancel();
            return handle;
        }
        final Context appCtx = context.getApplicationContext();
        SharedPreferences sp = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        ReleaseInfo cached = getCachedLatest(appCtx);
        if (!forceNetwork && !UpdatePolicy.silentCheckDue(System.currentTimeMillis(),
                sp.getLong(KEY_LAST_CHECK_MS, 0L), sp.getLong(KEY_LAST_ATTEMPT_MS, 0L), cached != null)) {
            CheckHandle handle = new CheckHandle(callback);
            handle.complete(cached, cached == null ? "自动检查稍后重试；可在设置中手动检查" : null);
            return handle;
        }
        return checkLatestNow(appCtx, callback);
    }

    public static CheckHandle checkLatestNow(Context context, CheckCallback callback) {
        final Context appCtx = context.getApplicationContext();
        final CheckHandle handle = new CheckHandle(callback);
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_ATTEMPT_MS, System.currentTimeMillis()).apply();
        handle.begin();
        CHECK_POOL.execute(() -> {
            if (handle.isFinished()) return;
            try {
                ReleaseInfo latest = fetchLatestReleaseSync(handle);
                if (handle.isFinished()) return;
                if (latest != null) saveCachedLatest(appCtx, latest);
                handle.complete(latest, latest != null ? null : "未找到有效的正式发行版");
            } catch (Exception error) {
                handle.complete(null, friendlyNetworkError(error));
            }
        });
        return handle;
    }

    public static ReleaseInfo getCurrentRelease(Context context) {
        ReleaseInfo cached = getCachedLatest(context);
        if (cached != null && cached.isCurrentVersion() && !TextUtils.isEmpty(cached.body)) return cached;
        for (ReleaseInfo release : getBuiltInHistory()) if (release.isCurrentVersion()) return release;
        return new ReleaseInfo("v" + BuildConfig.VERSION_NAME, BuildConfig.VERSION_NAME,
                "空叶定位 " + BuildConfig.VERSION_NAME, "暂无此版本的内置公告，可检查更新或查看 GitHub 发行说明。",
                "", RELEASES_PAGE_URL, "", "", 0L, false);
    }

    public static boolean shouldShowCurrentAnnouncement(Context context) {
        SharedPreferences preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String shown = preferences.getString(KEY_ANNOUNCEMENT_VERSION, "");
        if (shown.isEmpty()) {
            markCurrentAnnouncementShown(context);
            return false;
        }
        return UpdatePolicy.announcementDue(BuildConfig.VERSION_NAME, shown);
    }

    public static void markCurrentAnnouncementShown(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_ANNOUNCEMENT_VERSION, BuildConfig.VERSION_NAME).apply();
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

    private static ReleaseInfo fetchLatestReleaseSync(CheckHandle handle) throws Exception {
        Request req = new Request.Builder()
                .url(API_LATEST_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "KongyeLocation/" + BuildConfig.VERSION_NAME)
                .build();
        Call call = API_CLIENT.newCall(req);
        handle.attach(call);
        try (Response resp = call.execute()) {
            if (resp.code() == 403 || resp.code() == 429) {
                // GitHub REST API anonymous rate limit hit -> seamlessly fallback to web redirect (no API quota!)
                ReleaseInfo webFallback = fetchLatestViaWebRedirect(handle);
                if (webFallback != null) return webFallback;
            }
            if (resp.code() == 404) {
                List<ReleaseInfo> list = parseReleasesArray(fetchAllReleasesRawJson(handle));
                list.sort((a, b) -> compareVersions(b.versionName, a.versionName));
                return list.isEmpty() ? null : list.get(0);
            }
            if (!resp.isSuccessful() || resp.body() == null) {
                throw new IOException("HTTP " + resp.code());
            }
            JSONObject obj = new JSONObject(resp.body().string());
            return parseReleaseJson(obj);
        }
    }

    private static ReleaseInfo fetchLatestViaWebRedirect(CheckHandle handle) {
        try {
            Request req = new Request.Builder()
                    .url(RELEASES_PAGE_URL + "/latest")
                    .header("User-Agent", "Mozilla/5.0 (Android) KongyeLocation/" + BuildConfig.VERSION_NAME)
                    .build();
            Call call = API_CLIENT.newCall(req);
            handle.attach(call);
            try (Response resp = call.execute()) {
                if (!resp.isSuccessful()) return null;
                String finalUrl = resp.request().url().toString();
                int tagIdx = finalUrl.indexOf("/releases/tag/");
                if (tagIdx < 0) return null;
                String tag = finalUrl.substring(tagIdx + "/releases/tag/".length());
                int q = tag.indexOf('?');
                if (q > 0) tag = tag.substring(0, q);
                tag = tag.trim();
                if (!UpdatePolicy.isReleaseTag(tag)) return null;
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
        return fetchAllReleasesRawJson(null);
    }

    private static String fetchAllReleasesRawJson(CheckHandle handle) throws Exception {
        Request req = new Request.Builder()
                .url(API_RELEASES_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "KongyeLocation/" + BuildConfig.VERSION_NAME)
                .build();
        Call call = API_CLIENT.newCall(req);
        if (handle != null) handle.attach(call);
        try (Response resp = call.execute()) {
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
        if (obj == null || obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) return null;
        String tag = obj.optString("tag_name", "");
        if (!UpdatePolicy.isReleaseTag(tag)) return null;
        String ver = normalizeVersion(tag);
        String name = obj.optString("name", "");
        if (TextUtils.isEmpty(name)) name = "空叶定位 " + ver;
        String body = obj.optString("body", "").trim();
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
                "v1.0.31", "1.0.31", "空叶定位 1.0.31",
                "• 减少 Shizuku 点击的额外等待，保留目标识别、遮挡检查和输入异常停止保护。\n"
                        + "• 连点器设置可预览并保存跟随应用、浅色或深色悬浮样式，以及四种强调色。\n"
                        + "• 无障碍与 Shizuku 切换增加页面交接动画，不再突然跳变。\n"
                        + "• 明确显示全局默认与各点实际参数；可主动选择将参数应用到全部点。\n"
                        + "• 保持快速暂停，不补点或自动重新开始；1ms 不代表固定点击频率。\n"
                        + "• 改善发布草稿等待；正式版直接覆盖升级即可，不要卸载以免丢失数据。",
                "2027-01-03", REPO_URL + "/releases/tag/v1.0.31", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.30", "1.0.30", "空叶定位 1.0.30",
                "• 新增可选多点连点器，在悬浮窗口分别配置点位参数、加载和保存方案；需手动开始。\n"
                        + "• 可选 Shizuku 执行方式，需要在管理器启动、授权，并允许本应用悬浮窗。\n"
                        + "• 靠边入口改为圆角胶囊，图标栏不再显示计数；收起后点位仍可拖动，按下暂停立即停止后续调度。\n"
                        + "• 新配置默认按压和完成后间隔均为 1ms，旧方案保持原设置；实际速度受手机和目标应用影响。\n"
                        + "• 新增图案、纯色、文字与数字图标编辑；改善底部菜单、键盘和系统栏布局。\n"
                        + "• 品牌开屏默认开启，可在设置关闭；完善启动、主题与更新反馈。\n"
                        + "• 修复悬浮闪烁和恢复问题，完善权限与桌面快捷方式提示。\n"
                        + "• 正式版可直接覆盖升级保留数据，不要卸载；部分 x86_64 模拟器的分身启动问题仍未解决。",
                "2027-01-02", REPO_URL + "/releases/tag/v1.0.30", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.29", "1.0.29", "空叶定位 1.0.29",
                "• 长按分身卡片可重命名并恢复原名；名称编号默认隐藏，需要时勾选显示。\n"
                        + "• 可为分身选择自定义图片图标并自动裁剪，也可恢复原应用图标。\n"
                        + "• 每个分身可单独添加手机桌面快捷方式，改名或更换图标后会尝试更新已有入口。\n"
                        + "• 完善桌面快捷方式权限提示；名称和编号显示设置随备份保存。",
                "2026-12-31", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.28", "1.0.28", "空叶定位 1.0.28",
                "• 开启「后台常驻防掉线」后自动刷新保活状态，无需退出再进入设置。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.27", "1.0.27", "空叶定位 1.0.27",
                "• 在前台结束会议时，返回入会前的企业微信分身页面，避免直接回到桌面。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.26", "1.0.26", "空叶定位 1.0.26",
                "• 单应用共享跳转后，及时把系统授权结果交给后台会议。整屏共享保留原有流程。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.25", "1.0.25", "空叶定位 1.0.25",
                "• 恢复 1.0.23 的系统授权回调，修复 1.0.24 选择整屏共享后无法启动的问题。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.24", "1.0.24", "空叶定位 1.0.24",
                "• 优化单应用共享的授权回调，切换到所选应用后及时向会议传递结果。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.23", "1.0.23", "空叶定位 1.0.23",
                "• 确认屏幕共享后，本次会议页面暂停自动画中画，避免与共享控制条同时出现透明小窗。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.22", "1.0.22", "空叶定位 1.0.22",
                "• 修复 Android 17 共享屏幕时切出会议导致闪退、共享控制条消失的问题。\n"
                        + "• 静音和解除静音点击后立即反馈，3 秒仍未确认时提醒检查会议状态。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.21", "1.0.21", "空叶定位 1.0.21",
                "• 修复企业微信会议确认屏幕共享后闪退、需要重新入会的问题。\n"
                        + "• 静音或解除静音后，若按钮状态未及时更新，显示短暂的等待提示。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.20", "1.0.20", "空叶定位 1.0.20",
                "• 系统权限列表中显示为「#空叶定位」，方便查找悬浮窗开关。桌面图标名称保持不变。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.19", "1.0.19", "空叶定位 1.0.19",
                "• 首次使用提示和使用说明分为登录步骤与可选权限，方便快速查看。\n"
                        + "• 优化悬浮窗设置入口提示。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.18", "1.0.18", "空叶定位 1.0.18",
                "• 企业微信人脸识别缺少相机权限时，可在页面上申请授权或前往设置。也可长按企业微信卡片，选择「相机与会议权限」。",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.17", "1.0.17", "空叶定位 1.0.17",
                "• 调整会议屏幕共享流程，系统授权后启动前台服务并显示通知",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.16", "1.0.16", "空叶定位 1.0.16",
                "• 调整解除静音、共享时的权限页跳转，避免回到企业微信首页\n"
                        + "• 入会时若缺少麦克风权限，可申请授权或跳过并只收听",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.15", "1.0.15", "空叶定位 1.0.15",
                "• 在分身内直接打开企业微信内部页面，避免选择企业时误跳原版",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.14", "1.0.14", "空叶定位 1.0.14",
                "• 为企业微信分身增加启动超时提示，避免一直停在加载页\n"
                        + "• 长按企业微信卡片可管理麦克风、摄像头与悬浮窗权限，并可选择在回到桌面时使用系统画中画\n"
                        + "• 调整会议解除静音时的权限页跳转，减少意外切回企业微信首页的情况\n"
                        + "• 拍照和扫一扫前检查相机权限，允许后再打开相机",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.13", "1.0.13", "空叶定位 1.0.13",
                "• 修复企业微信分身因日志目录无法写入而在启动时闪退的问题\n"
                        + "• 启动时补建缺失的目录，主目录不可用时尝试分身内的备用目录",
                "2026-12-22", "", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.12", "1.0.12", "空叶定位 1.0.12",
                "• 减少打开应用和返回页面时的等待，修复连续预览时可能漏掉新请求的问题\n"
                        + "• 分开保存同名附件的临时副本，改善压缩包和图片的外部预览\n"
                        + "• 修正部分系统版本的麦克风和音频焦点调用参数",
                "2026-12-20", REPO_URL + "/releases/tag/v1.0.12", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.11", "1.0.11", "空叶定位 1.0.11",
                "• 保存图片时核对相册发布结果，避免重试时复用未公开的图片\n"
                        + "• 拒绝通知后不再自动重复申请，可在设置里重新开启\n"
                        + "• 检查更新失败时也可查看更新历史，减少窗口切换时的首页重绘",
                "2026-12-20", REPO_URL + "/releases/tag/v1.0.11", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.10", "1.0.10", "空叶定位 1.0.10",
                "• 喜鹊儿卡片新增「课前定位检查」，显示手机最新定位精度\n"
                        + "• 使用虚拟位置冷启动喜鹊儿时提醒核对位置\n"
                        + "• 确认后仅将所选喜鹊儿恢复为真实位置并重新打开，可同时开启本机诊断",
                "2026-12-18", REPO_URL + "/releases/tag/v1.0.10", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.9", "1.0.9", "空叶定位 1.0.9",
                "• 修复企业微信中点击已下载的 ZIP 无反应或误入分享自检的问题\n"
                        + "• 修复图片保存进私有空间后，系统相册无法显示的问题\n"
                        + "• 显式保存到相册时交给系统媒体库，保留空间内原文件\n"
                        + "• 兼容新版 Android 服务解绑接口，避免部分服务退出时崩溃",
                "2026-12-15", REPO_URL + "/releases/tag/v1.0.9", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.8", "1.0.8", "空叶定位 1.0.8",
                "• 首次进入时请求照片和视频权限，避免空间应用相册显示为空\n"
                        + "• 设置新增照片和视频入口，查看当前范围、重新授权或打开系统权限设置\n"
                        + "• 支持全部、部分和拒绝访问；拒绝后不重复弹出，通知授权依次显示",
                "2026-12-11", REPO_URL + "/releases/tag/v1.0.8", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.7", "1.0.7", "空叶定位 1.0.7",
                "• 新增喜鹊定位诊断，无需连接电脑即可记录本机定位与权限状态\n"
                        + "• 支持标记问题时间、导出 TXT 和清空记录，开启后 24 小时自动停止\n"
                        + "• 诊断默认关闭，只保存在手机，不读取学生名单、聊天或操作签到",
                "2026-12-10", REPO_URL + "/releases/tag/v1.0.7", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.6", "1.0.6", "空叶定位 1.0.6",
                "• 补齐附近 Wi-Fi 设备权限，解决部分应用把该权限缺失提示为无法定位的问题\n"
                        + "• 启动声明该权限的空间应用时，按需请求系统附近设备授权\n"
                        + "• 拒绝授权仍可进入应用，权限检查保持系统真实结果",
                "2026-12-10", REPO_URL + "/releases/tag/v1.0.6", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.5", "1.0.5", "空叶定位 1.0.5",
                "• 补齐页面内百度定位客户端的虚拟位置回调适配\n"
                        + "• 选定地点缺少城市文字时，仍可返回有效的选定坐标\n"
                        + "• 补齐应用权限状态信息，与系统实际授权结果保持一致",
                "2026-12-10", REPO_URL + "/releases/tag/v1.0.5", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.4", "1.0.4", "空叶定位 1.0.4",
                "• 优化明暗主题与桌面图标同步时机，减少回桌面时新旧图标移动覆盖\n"
                        + "• 主页面使用稳定任务入口，切换图标时不再关闭正在使用的页面\n"
                        + "• 新版 Android 批量切换桌面入口，避免短暂出现多个图标\n"
                        + "• 保留图标跟随主题；极快返回时，部分系统桌面仍可能播放替换动画",
                "2026-12-05", REPO_URL + "/releases/tag/v1.0.4", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.3", "1.0.3", "空叶定位 1.0.3",
                "• 修复新版 Android 中系统已授权、空间内应用兼容权限检查仍误报拒绝的问题\n"
                        + "• 适配新版 AppOps 权限身份链和服务缓存，保留系统对未授权操作的拒绝结果",
                "2026-12-04", REPO_URL + "/releases/tag/v1.0.3", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.2", "1.0.2", "空叶定位 1.0.2",
                "• 修复更新说明中标题、加粗等 Markdown 标记直接显示的问题\n"
                        + "• 更新弹窗与更新历史统一说明排版，长说明支持滚动查看\n"
                        + "• 已安装版本高于线上发行版时，显示对应的本机版本说明和日期",
                "2026-12-03", REPO_URL + "/releases/tag/v1.0.2", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.1", "1.0.1", "空叶定位 1.0.1",
                "• 分享优先复用同一应用空间的现有任务，减少最近任务中的重复卡片\n"
                        + "• 统一最近任务图标样式，标明应用来源\n"
                        + "• 修复企业微信转发确认等透明窗口显示黑色背景的问题",
                "2026-12-03", REPO_URL + "/releases/tag/v1.0.1", "", "", 0L, false));
        list.add(new ReleaseInfo(
                "v1.0.0", "1.0.0", "空叶定位 1.0.0",
                "• 全新「用空间内的应用打开」底部浮层：支持从系统分享与打开方式将文件、多文件、文字或链接直接转交空间内应用及分身，保留原文件名与只读权限，采用圆角方形图标、内容预览条与日夜自适应卡片\n"
                        + "• 地图搜索候选列表默认折叠，点击整行展开/收起并在选定地点后自动收起，为地图视野留出更大空间\n"
                        + "• 内置完整中国行政区划代码表，补全城市与行政区划信息，兼容主流定位 SDK 并在切换位置后及时刷新\n"
                        + "• 升级通知与角标同步：显示来源应用与未读数量，修复打开应用过早清空未读的问题，补充索尼桌面与新版 ColorOS 数字角标适配\n"
                        + "• 深度适配新版 Android（含 Android 16 / 17）：完善空间内应用兼容规则、独立网络策略、异步广播与屏幕恢复、服务绑定生命周期及页面返回交互稳定性\n"
                        + "• 检查更新弹窗快捷入口改为直达应用内「更新历史」页面",
                "2026-12-02", REPO_URL + "/releases/tag/v1.0.0", "", "", 0L, false));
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

    public static boolean canInstallRelease(Context context) {
        return context != null && "com.kongye.sandbox".equals(context.getPackageName());
    }

    public static boolean installDownloadedApk(Activity activity, File apkFile) {
        if (!canInstallRelease(activity)) {
            if (activity != null) Toast.makeText(activity,
                    "这是独立调试包，请在正式版中安装更新；不会覆盖或卸载正式版", Toast.LENGTH_LONG).show();
            return false;
        }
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
