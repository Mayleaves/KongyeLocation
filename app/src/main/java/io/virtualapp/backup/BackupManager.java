package io.virtualapp.backup;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.Base64;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.remote.InstalledAppInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import io.virtualapp.BuildConfig;
import io.virtualapp.home.AppNames;
import io.virtualapp.home.CloneNameStore;
import io.virtualapp.home.DesktopShortcuts;
import io.virtualapp.location.AppLocationStore;
import io.virtualapp.ui.UiKit;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Local SAF File Backup & WebDAV Cloud Backup Manager:
 * - Exports & restores all per-app/per-space virtual locations, global default location,
 *   saved favorite places, and appearance mode in a human-readable UTF-8 JSON archive.
 * - Supports standard WebDAV servers (坚果云 / Alist / Nextcloud / 群晖 NAS / InfiniCloud).
 */
public final class BackupManager {

    private static final String SCHEMA_TAG = "kongye_location_backup_v1";
    private static final String LOC_PREFS = "kongye_app_locations";
    private static final String LEGACY_PREFS = "sandbox-position";
    private static final String WEBDAV_PREFS = "kongye_webdav_prefs";
    private static final String KEY_LOCAL_HISTORY = "local_backup_history_json";
    private static final String REMOTE_FILE_NAME = "kongye_location_backup.json";

    public static final class LocalBackupRecord {
        public final String uriString;
        public final String displayName;
        public final String exportedAt;
        public final long sizeBytes;

        public LocalBackupRecord(String uriString, String displayName, String exportedAt, long sizeBytes) {
            this.uriString = uriString != null ? uriString : "";
            this.displayName = !TextUtils.isEmpty(displayName) ? displayName : "本地备份.json";
            this.exportedAt = exportedAt != null ? exportedAt : "";
            this.sizeBytes = sizeBytes;
        }
    }

    private static final OkHttpClient DAV_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build();

    public static final class WebDavConfig {
        public final String serverUrl;
        public final String username;
        public final String password;
        public final String remoteDir;

        public WebDavConfig(String serverUrl, String username, String password, String remoteDir) {
            this.serverUrl = serverUrl != null ? serverUrl.trim() : "";
            this.username = username != null ? username.trim() : "";
            this.password = password != null ? password : "";
            this.remoteDir = normalizeRemoteDir(remoteDir);
        }

        public boolean isConfigured() {
            return !serverUrl.isEmpty() && !username.isEmpty() && !password.isEmpty();
        }
    }

    public static final class RestoreSummary {
        public final int appLocationCount;
        public final int favoriteCount;
        public final String exportedAt;

        public RestoreSummary(int appLocationCount, int favoriteCount, String exportedAt) {
            this.appLocationCount = appLocationCount;
            this.favoriteCount = favoriteCount;
            this.exportedAt = exportedAt != null ? exportedAt : "";
        }

        public String toDisplayMessage() {
            return "恢复成功：已还原 " + appLocationCount + " 个应用定位与 " + favoriteCount + " 个收藏地址";
        }
    }

    private BackupManager() {
    }

    public static String normalizeRemoteDir(String dir) {
        if (dir == null || dir.trim().isEmpty()) {
            return "/KongyeLocation/";
        }
        String d = dir.trim().replace('\\', '/');
        if (!d.startsWith("/")) d = "/" + d;
        if (!d.endsWith("/")) d = d + "/";
        return d;
    }

    public static WebDavConfig getWebDavConfig(Context context) {
        SharedPreferences sp = context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE);
        return new WebDavConfig(
                sp.getString("server_url", ""),
                sp.getString("username", ""),
                sp.getString("password", ""),
                sp.getString("remote_dir", "/KongyeLocation/"));
    }

    public static void saveWebDavConfig(Context context, WebDavConfig cfg) {
        context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("server_url", cfg.serverUrl)
                .putString("username", cfg.username)
                .putString("password", cfg.password)
                .putString("remote_dir", cfg.remoteDir)
                .apply();
    }

    public static void clearWebDavConfig(Context context) {
        context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove("server_url")
                .remove("username")
                .remove("password")
                .remove("remote_dir")
                .remove("last_sync")
                .apply();
    }

    public static String getLastWebDavSyncStatus(Context context) {
        return context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE)
                .getString("last_sync", "");
    }

    private static void setLastWebDavSyncStatus(Context context, String status) {
        context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("last_sync", status)
                .apply();
    }

    public static String getLastLocalBackupStatus(Context context) {
        return context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE)
                .getString("last_local", "");
    }

    private static void setLastLocalBackupStatus(Context context, String status) {
        context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("last_local", status)
                .apply();
    }

    public static Intent createLocalExportIntent() {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, "空叶定位备份_" + ts + ".json");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        return intent;
    }

    public static Intent createLocalImportIntent() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/json", "text/json", "text/plain", "application/octet-stream"
        });
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        return intent;
    }

    public static Intent createLocalDeleteIntent() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/json", "text/json", "text/plain", "application/octet-stream"
        });
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        return intent;
    }

    public static String exportBackupJson(Context context) throws JSONException {
        // Ensure default favorites are initialized before exporting
        AppLocationStore.getFavorites(context);

        JSONObject root = new JSONObject();
        root.put("schema", SCHEMA_TAG);
        root.put("version", 1);
        root.put("appVersion", BuildConfig.VERSION_NAME);
        String nowStr = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
        root.put("exportedAt", nowStr);

        root.put("locations", dumpPreferences(context.getSharedPreferences(LOC_PREFS, Context.MODE_PRIVATE)));
        root.put("legacyPosition", dumpPreferences(context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)));
        root.put("themeMode", UiKit.getThemeMode(context));
        root.put("splashEnabled", UiKit.isSplashEnabled(context));
        CloneNameStore.Snapshot appearance = AppNames.appearance(context);
        root.put("appNames", new JSONObject(appearance.names));
        JSONArray numbered = new JSONArray();
        for (String key : appearance.numbered) numbered.put(key);
        root.put("appNumbered", numbered);

        JSONArray installedArr = new JSONArray();
        try {
            if (VirtualCore.get().isStartup()) {
                List<InstalledAppInfo> apps = VirtualCore.get().getInstalledApps(0);
                if (apps != null) {
                    for (InstalledAppInfo info : apps) {
                        if (info == null || "com.kongye.sandboxprobe".equals(info.packageName)) continue;
                        JSONObject item = new JSONObject();
                        item.put("packageName", info.packageName);
                        JSONArray usersArr = new JSONArray();
                        int[] users = info.getInstalledUsers();
                        if (users != null) {
                            for (int u : users) usersArr.put(u);
                        }
                        item.put("users", usersArr);
                        installedArr.put(item);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        root.put("installedApps", installedArr);
        return root.toString(2);
    }

    public static RestoreSummary importBackupJson(Context context, String rawJson) throws JSONException {
        if (TextUtils.isEmpty(rawJson)) {
            throw new JSONException("备份文件内容为空");
        }
        String trimmed = rawJson.trim();
        if (trimmed.startsWith("\uFEFF")) {
            trimmed = trimmed.substring(1);
        }
        JSONObject root = new JSONObject(trimmed);
        JSONObject locObj = root.optJSONObject("locations");
        if (locObj == null) {
            throw new JSONException("不是有效的空叶定位备份文件");
        }

        Boolean splashEnabled = null;
        if (root.has("splashEnabled")) {
            Object splash = root.get("splashEnabled");
            if (!(splash instanceof Boolean)) throw new JSONException("开屏动画设置格式无效");
            splashEnabled = (Boolean) splash;
        }

        // Missing names in older archives must not erase names created by a newer version.
        JSONObject namesObject = root.optJSONObject("appNames");
        if (root.has("appNames") && namesObject == null) throw new JSONException("分身名称备份格式无效");
        Map<String, String> names = namesObject == null ? null : new HashMap<>();
        if (namesObject != null) {
            Iterator<String> keys = namesObject.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = namesObject.get(key);
                if (!(value instanceof String)) throw new JSONException("分身名称备份格式无效");
                names.put(key, (String) value);
            }
        }
        JSONArray numberedArray = root.optJSONArray("appNumbered");
        if (root.has("appNumbered") && numberedArray == null) throw new JSONException("编号显示设置格式无效");
        Set<String> numbered = numberedArray == null ? null : new HashSet<>();
        if (numberedArray != null) {
            for (int i = 0; i < numberedArray.length(); i++) {
                Object value = numberedArray.get(i);
                if (!(value instanceof String)) throw new JSONException("编号显示设置格式无效");
                numbered.add((String) value);
            }
        }
        if (names != null || numbered != null) {
            try {
                AppNames.restore(context, names != null ? names : AppNames.snapshot(context), numbered);
            } catch (IOException | IllegalArgumentException error) {
                throw new JSONException("无法恢复显示设置：" + error.getMessage());
            }
        }

        SharedPreferences locSp = context.getSharedPreferences(LOC_PREFS, Context.MODE_PRIVATE);
        applyTypedPreferences(locSp, locObj, true);

        JSONObject legacyObj = root.optJSONObject("legacyPosition");
        if (legacyObj != null) {
            applyTypedPreferences(
                    context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE),
                    legacyObj,
                    false);
        }

        if (root.has("themeMode")) {
            int mode = root.optInt("themeMode", UiKit.getThemeMode(context));
            UiKit.setThemeMode(context, mode);
        }

        if (splashEnabled != null) UiKit.setSplashEnabled(context, splashEnabled);

        AppLocationStore.syncAll(context);
        if ((namesObject != null || numberedArray != null) && VirtualCore.get().isStartup()) {
            try {
                if (!DesktopShortcuts.refreshPinnedNames(context)) {
                    android.util.Log.w("KongyeShortcuts", "Pinned names update was rate limited after restore");
                }
            } catch (RuntimeException error) {
                android.util.Log.w("KongyeShortcuts", "Unable to refresh pinned names after restore", error);
            }
        }

        int appLocCount = 0;
        Map<String, ?> allAfter = locSp.getAll();
        if (allAfter != null) {
            for (String k : allAfter.keySet()) {
                if (k != null && k.startsWith("u") && k.endsWith("_mode")) {
                    appLocCount++;
                }
            }
        }
        int favCount = AppLocationStore.getFavorites(context).size();
        return new RestoreSummary(appLocCount, favCount, root.optString("exportedAt", ""));
    }

    public static void writeBackupToUri(Context context, Uri uri) throws IOException, JSONException {
        String json = exportBackupJson(context);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("无法写入目标文件");
            out.write(bytes);
            out.flush();
        }
        try {
            context.getContentResolver().takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
        String ts = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date());
        String fullTs = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date());
        String displayName = queryUriDisplayName(context, uri);
        recordLocalBackup(context, new LocalBackupRecord(uri.toString(), displayName, fullTs, bytes.length));
        setLastLocalBackupStatus(context, "已导出 " + ts);
    }

    public static String queryUriDisplayName(Context context, Uri uri) {
        if (context == null || uri == null) return "空叶定位备份.json";
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(
                    uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (!TextUtils.isEmpty(name)) return name;
            }
        } catch (Throwable ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        String last = uri.getLastPathSegment();
        if (!TextUtils.isEmpty(last)) {
            int slash = last.lastIndexOf('/');
            return slash >= 0 && slash < last.length() - 1 ? last.substring(slash + 1) : last;
        }
        return "空叶定位备份.json";
    }

    public static List<LocalBackupRecord> listLocalBackups(Context context) {
        List<LocalBackupRecord> out = new ArrayList<>();
        if (context == null) return out;
        String raw = context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LOCAL_HISTORY, "");
        if (TextUtils.isEmpty(raw)) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String uri = o.optString("uri", "");
                if (TextUtils.isEmpty(uri)) continue;
                out.add(new LocalBackupRecord(
                        uri,
                        o.optString("name", "本地备份.json"),
                        o.optString("time", ""),
                        o.optLong("size", 0L)));
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    private static void recordLocalBackup(Context context, LocalBackupRecord record) {
        if (context == null || record == null || TextUtils.isEmpty(record.uriString)) return;
        List<LocalBackupRecord> list = listLocalBackups(context);
        List<LocalBackupRecord> updated = new ArrayList<>();
        updated.add(record);
        for (LocalBackupRecord item : list) {
            if (!record.uriString.equals(item.uriString) && updated.size() < 20) {
                updated.add(item);
            }
        }
        saveLocalBackupList(context, updated);
    }

    public static void removeLocalBackupRecord(Context context, String uriString) {
        if (context == null || TextUtils.isEmpty(uriString)) return;
        List<LocalBackupRecord> list = listLocalBackups(context);
        List<LocalBackupRecord> kept = new ArrayList<>();
        for (LocalBackupRecord item : list) {
            if (!uriString.equals(item.uriString)) {
                kept.add(item);
            }
        }
        saveLocalBackupList(context, kept);
        if (kept.isEmpty()) {
            setLastLocalBackupStatus(context, "");
        }
    }

    private static void saveLocalBackupList(Context context, List<LocalBackupRecord> list) {
        JSONArray arr = new JSONArray();
        for (LocalBackupRecord r : list) {
            try {
                arr.put(new JSONObject()
                        .put("uri", r.uriString)
                        .put("name", r.displayName)
                        .put("time", r.exportedAt)
                        .put("size", r.sizeBytes));
            } catch (JSONException ignored) {
            }
        }
        context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LOCAL_HISTORY, arr.toString())
                .apply();
    }

    public static String deleteLocalBackup(Context context, Uri uri) throws IOException {
        if (context == null || uri == null) {
            throw new IOException("无效的本地备份文件");
        }
        ContentResolver cr = context.getContentResolver();
        boolean deleted = false;
        Throwable deleteError = null;
        try {
            deleted = DocumentsContract.deleteDocument(cr, uri);
        } catch (Throwable e) {
            deleteError = e;
        }
        if (!deleted) {
            try {
                deleted = cr.delete(uri, null, null) > 0;
            } catch (Throwable ignored) {
            }
        }
        // Check if document is already absent (e.g. removed manually by user in file manager)
        boolean stillExists = false;
        if (!deleted) {
            try (InputStream probe = cr.openInputStream(uri)) {
                stillExists = (probe != null);
            } catch (Throwable ignored) {
                stillExists = false;
            }
        }
        removeLocalBackupRecord(context, uri.toString());
        if (deleted) {
            String ts = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date());
            setLastLocalBackupStatus(context, "已删除 " + ts);
            return "已删除本地备份文件";
        }
        if (!stillExists) {
            return "本地备份文件已不存在，已清理记录";
        }
        throw new IOException(deleteError != null && deleteError.getMessage() != null
                ? ("系统文件提供方拒绝删除：" + deleteError.getMessage())
                : "系统文件管理器不允许直接删除该文件，请点击「选择本地备份文件删除」或前往文件管理删除");
    }

    public static RestoreSummary restoreBackupFromUri(Context context, Uri uri) throws IOException, JSONException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("无法读取所选备份文件");
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
        }
        RestoreSummary summary = importBackupJson(context, new String(bos.toByteArray(), StandardCharsets.UTF_8));
        String ts = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date());
        setLastLocalBackupStatus(context, "已恢复 " + ts);
        return summary;
    }

    public static String testWebDavConnection(WebDavConfig cfg) throws IOException {
        validateWebDavConfig(cfg);
        ensureRemoteCollection(cfg);
        return "连接成功，远程目录已就绪";
    }

    public static String uploadToWebDav(Context context, WebDavConfig cfg) throws IOException, JSONException {
        validateWebDavConfig(cfg);
        ensureRemoteCollection(cfg);

        String json = exportBackupJson(context);
        String fileUrl = buildRemoteFileUrl(cfg);
        Request putReq = new Request.Builder()
                .url(fileUrl)
                .header("Authorization", basicAuth(cfg))
                .put(RequestBody.create(
                        MediaType.parse("application/json; charset=utf-8"),
                        json.getBytes(StandardCharsets.UTF_8)))
                .build();

        try (Response resp = DAV_CLIENT.newCall(putReq).execute()) {
            int code = resp.code();
            if (code == 401 || code == 403) {
                throw new IOException("认证失败 (HTTP " + code + ")，请检查账号或应用专用密码");
            }
            if (code < 200 || code >= 300) {
                throw new IOException("上传失败 (HTTP " + code + ")");
            }
        }

        String ts = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date());
        setLastWebDavSyncStatus(context, "已云备 " + ts);
        return "WebDAV 云备份成功 (" + ts + ")";
    }

    public static RestoreSummary restoreFromWebDav(Context context, WebDavConfig cfg) throws IOException, JSONException {
        validateWebDavConfig(cfg);
        String fileUrl = buildRemoteFileUrl(cfg);
        Request getReq = new Request.Builder()
                .url(fileUrl)
                .header("Authorization", basicAuth(cfg))
                .get()
                .build();

        String bodyText;
        try (Response resp = DAV_CLIENT.newCall(getReq).execute()) {
            int code = resp.code();
            if (code == 404) {
                throw new IOException("云端未找到备份文件 (" + cfg.remoteDir + REMOTE_FILE_NAME + ")，请先上传一次备份");
            }
            if (code == 401 || code == 403) {
                throw new IOException("认证失败 (HTTP " + code + ")，请检查账号或应用专用密码");
            }
            if (code < 200 || code >= 300) {
                throw new IOException("下载失败 (HTTP " + code + ")");
            }
            ResponseBody rb = resp.body();
            bodyText = rb != null ? new String(rb.bytes(), StandardCharsets.UTF_8) : "";
        }

        RestoreSummary summary = importBackupJson(context, bodyText);
        String ts = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date());
        setLastWebDavSyncStatus(context, "已恢复 " + ts);
        return summary;
    }

    public static String deleteFromWebDav(Context context, WebDavConfig cfg) throws IOException {
        validateWebDavConfig(cfg);
        String fileUrl = buildRemoteFileUrl(cfg);
        Request delReq = new Request.Builder()
                .url(fileUrl)
                .header("Authorization", basicAuth(cfg))
                .delete()
                .build();

        try (Response resp = DAV_CLIENT.newCall(delReq).execute()) {
            int code = resp.code();
            if (code == 404) {
                setLastWebDavSyncStatus(context, "");
                return "云端备份文件不存在或已被删除";
            }
            if (code == 401 || code == 403) {
                throw new IOException("认证失败 (HTTP " + code + ")，请检查账号或应用专用密码");
            }
            if (code < 200 || code >= 300) {
                throw new IOException("删除云端备份失败 (HTTP " + code + ")");
            }
        }

        String ts = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date());
        setLastWebDavSyncStatus(context, "已删云备 " + ts);
        return "已删除 WebDAV 云端备份 (" + cfg.remoteDir + REMOTE_FILE_NAME + ")";
    }

    private static void validateWebDavConfig(WebDavConfig cfg) throws IOException {
        if (cfg == null || cfg.serverUrl.isEmpty()) {
            throw new IOException("请填写 WebDAV 服务器地址");
        }
        String lower = cfg.serverUrl.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw new IOException("服务器地址需以 https:// 或 http:// 开头");
        }
        if (cfg.username.isEmpty() || cfg.password.isEmpty()) {
            throw new IOException("请填写 WebDAV 用户名与应用密码");
        }
    }

    private static String buildBaseServerUrl(WebDavConfig cfg) {
        String base = cfg.serverUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }

    private static String buildRemoteFileUrl(WebDavConfig cfg) {
        return buildBaseServerUrl(cfg) + cfg.remoteDir + REMOTE_FILE_NAME;
    }

    private static void ensureRemoteCollection(WebDavConfig cfg) throws IOException {
        String base = buildBaseServerUrl(cfg);
        String auth = basicAuth(cfg);
        String propfindXml = "<?xml version=\"1.0\" encoding=\"utf-8\"?><D:propfind xmlns:D=\"DAV:\"><D:prop><D:resourcetype/></D:prop></D:propfind>";

        // First probe base server reachability & credentials
        Request baseProbe = new Request.Builder()
                .url(base + "/")
                .header("Authorization", auth)
                .header("Depth", "0")
                .method("PROPFIND", RequestBody.create(
                        MediaType.parse("application/xml; charset=utf-8"), propfindXml))
                .build();
        try (Response r = DAV_CLIENT.newCall(baseProbe).execute()) {
            int c = r.code();
            if (c == 401 || c == 403) {
                throw new IOException("账号或应用密码错误 (HTTP " + c + ")");
            }
        }

        // Ensure each directory segment in remoteDir exists
        String[] parts = cfg.remoteDir.split("/");
        StringBuilder curPath = new StringBuilder("/");
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            curPath.append(p).append("/");
            String dirUrl = base + curPath;
            Request checkDir = new Request.Builder()
                    .url(dirUrl)
                    .header("Authorization", auth)
                    .header("Depth", "0")
                    .method("PROPFIND", RequestBody.create(
                            MediaType.parse("application/xml; charset=utf-8"), propfindXml))
                    .build();
            int checkCode;
            try (Response r = DAV_CLIENT.newCall(checkDir).execute()) {
                checkCode = r.code();
            }
            if (checkCode == 404 || checkCode == 409) {
                Request mkcol = new Request.Builder()
                        .url(dirUrl)
                        .header("Authorization", auth)
                        .method("MKCOL", null)
                        .build();
                try (Response mkResp = DAV_CLIENT.newCall(mkcol).execute()) {
                    int mkCode = mkResp.code();
                    if (mkCode == 401 || mkCode == 403) {
                        throw new IOException("无目录创建权限 (HTTP " + mkCode + ")");
                    }
                    if (mkCode != 201 && mkCode != 200 && mkCode != 204 && mkCode != 405) {
                        throw new IOException("无法创建远程目录 " + curPath + " (HTTP " + mkCode + ")");
                    }
                }
            } else if (checkCode == 401 || checkCode == 403) {
                throw new IOException("认证失败 (HTTP " + checkCode + ")");
            }
        }
    }

    private static String basicAuth(WebDavConfig cfg) {
        byte[] raw = (cfg.username + ":" + cfg.password).getBytes(StandardCharsets.UTF_8);
        return "Basic " + Base64.encodeToString(raw, Base64.NO_WRAP);
    }

    private static JSONObject dumpPreferences(SharedPreferences sp) throws JSONException {
        JSONObject out = new JSONObject();
        Map<String, ?> all = sp.getAll();
        if (all == null) return out;
        for (Map.Entry<String, ?> e : all.entrySet()) {
            String key = e.getKey();
            Object val = e.getValue();
            if (key == null || val == null) continue;
            JSONObject entry = new JSONObject();
            if (val instanceof Boolean) {
                entry.put("t", "b").put("v", (Boolean) val);
            } else if (val instanceof Integer) {
                entry.put("t", "i").put("v", (Integer) val);
            } else if (val instanceof Long) {
                entry.put("t", "l").put("v", (Long) val);
            } else if (val instanceof Float) {
                entry.put("t", "f").put("v", ((Float) val).doubleValue());
            } else if (val instanceof String) {
                entry.put("t", "s").put("v", (String) val);
            } else {
                continue;
            }
            out.put(key, entry);
        }
        return out;
    }

    private static void applyTypedPreferences(SharedPreferences sp, JSONObject dumped, boolean clearFirst) {
        SharedPreferences.Editor ed = sp.edit();
        if (clearFirst) {
            ed.clear();
        }
        Iterator<String> keys = dumped.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            JSONObject item = dumped.optJSONObject(k);
            if (item == null) continue;
            String t = item.optString("t", "");
            if ("b".equals(t)) {
                ed.putBoolean(k, item.optBoolean("v", false));
            } else if ("i".equals(t)) {
                ed.putInt(k, item.optInt("v", 0));
            } else if ("l".equals(t)) {
                ed.putLong(k, item.optLong("v", 0L));
            } else if ("f".equals(t)) {
                ed.putFloat(k, (float) item.optDouble("v", 0.0));
            } else if ("s".equals(t)) {
                ed.putString(k, item.optString("v", ""));
            }
        }
        ed.commit();
    }
}
