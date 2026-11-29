package io.virtualapp.location;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.ipc.VirtualLocationManager;
import com.lody.virtual.remote.InstalledAppInfo;
import com.lody.virtual.remote.vloc.VLocation;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Manages per-app (and per-space userId) personalized virtual locations,
 * sandbox default location, and saved favorite places, keeping VirtualLocationManager synchronized.
 */
public final class AppLocationStore {

    private static final String PREF_NAME = "kongye_app_locations";
    private static final String LEGACY_PREF = "sandbox-position";

    public static final int MODE_REAL = VirtualLocationManager.MODE_CLOSE;       // 0
    public static final int MODE_GLOBAL = VirtualLocationManager.MODE_USE_GLOBAL; // 1
    public static final int MODE_CUSTOM = VirtualLocationManager.MODE_USE_SELF;   // 2

    public static final class LocationConfig {
        public final int mode;
        public final GeoPoint point; // may be null if mode == MODE_REAL and never set
        public final String name;
        public final String address;

        public LocationConfig(int mode, GeoPoint point, String name, String address) {
            this.mode = mode;
            this.point = point;
            this.name = name != null ? name : "";
            this.address = address != null ? address : "";
        }

        public String displayLabel(LocationConfig globalFallback) {
            if (mode == MODE_CUSTOM && point != null) {
                return !name.isEmpty() ? name : point.formatShort();
            }
            if (mode == MODE_GLOBAL && globalFallback != null && globalFallback.point != null) {
                String gName = !globalFallback.name.isEmpty()
                        ? globalFallback.name
                        : globalFallback.point.formatShort();
                return "默认 · " + gName;
            }
            return "真实位置";
        }

        public boolean isVirtualActive(LocationConfig globalFallback) {
            if (mode == MODE_CUSTOM) return point != null;
            if (mode == MODE_GLOBAL) return globalFallback != null && globalFallback.point != null;
            return false;
        }
    }

    public static final class SavedPlace {
        public final String name;
        public final String address;
        public final GeoPoint point;

        public SavedPlace(String name, String address, GeoPoint point) {
            this.name = name;
            this.address = address != null ? address : "";
            this.point = point;
        }
    }

    private AppLocationStore() {
    }

    private static SharedPreferences prefs(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (!p.getBoolean("_migrated_v2", false)) {
            migrateLegacyIfNeeded(context, p);
        }
        return p;
    }

    private static void migrateLegacyIfNeeded(Context context, SharedPreferences p) {
        SharedPreferences.Editor ed = p.edit().putBoolean("_migrated_v2", true);
        try {
            SharedPreferences legacy = context.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE);
            String latStr = legacy.getString("lat", "");
            String lonStr = legacy.getString("lon", "");
            if (!TextUtils.isEmpty(latStr) && !TextUtils.isEmpty(lonStr)) {
                GeoPoint pt = GeoPoint.parse(latStr, lonStr);
                ed.putBoolean("global_enabled", true)
                        .putString("global_lat", Double.toString(pt.latitude))
                        .putString("global_lon", Double.toString(pt.longitude))
                        .putString("global_name", "已保存坐标")
                        .putString("global_addr", pt.formatExact());
            }
        } catch (RuntimeException ignored) {
        }
        ed.apply();
    }

    private static String appPrefix(String pkg, int userId) {
        return "u" + userId + "_" + pkg + "_";
    }

    public static LocationConfig getGlobalConfig(Context context) {
        SharedPreferences p = prefs(context);
        boolean enabled = p.getBoolean("global_enabled", false);
        GeoPoint pt = readPoint(p, "global_lat", "global_lon");
        String name = p.getString("global_name", "");
        String addr = p.getString("global_addr", "");
        return new LocationConfig(enabled && pt != null ? MODE_GLOBAL : MODE_REAL, pt, name, addr);
    }

    public static void setGlobalLocation(Context context, GeoPoint point, String name, String address) {
        SharedPreferences p = prefs(context);
        p.edit()
                .putBoolean("global_enabled", true)
                .putString("global_lat", Double.toString(point.latitude))
                .putString("global_lon", Double.toString(point.longitude))
                .putString("global_name", name != null ? name : "")
                .putString("global_addr", address != null ? address : "")
                .apply();
        pushGlobalToEngine(point);
    }

    public static void clearGlobalLocation(Context context) {
        prefs(context).edit().putBoolean("global_enabled", false).apply();
        syncAll(context);
    }

    public static LocationConfig getAppConfig(Context context, String pkg, int userId) {
        SharedPreferences p = prefs(context);
        String prefix = appPrefix(pkg, userId);
        GeoPoint pt = readPoint(p, prefix + "lat", prefix + "lon");
        int defaultMode = MODE_REAL;
        if (!p.contains(prefix + "mode")) {
            // Check if VirtualLocationManager already has an existing location configured (e.g. via CmdReceiver)
            try {
                if (VirtualCore.get().isStartup()) {
                    int engineMode = VirtualLocationManager.get().getMode(userId, pkg);
                    VLocation engineLoc = VirtualLocationManager.get().getLocation(userId, pkg);
                    if (engineMode == MODE_CUSTOM && engineLoc != null && !engineLoc.isEmpty()) {
                        GeoPoint fromEngine = new GeoPoint(engineLoc.latitude, engineLoc.longitude);
                        return new LocationConfig(MODE_CUSTOM, fromEngine, fromEngine.formatShort(), "");
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        int mode = p.getInt(prefix + "mode", defaultMode);
        String name = p.getString(prefix + "name", "");
        String addr = p.getString(prefix + "addr", "");
        if (mode == MODE_CUSTOM && pt == null) {
            mode = MODE_REAL;
        }
        return new LocationConfig(mode, pt, name, addr);
    }

    public static void setAppCustomLocation(Context context, String pkg, int userId,
                                            GeoPoint point, String name, String address) {
        SharedPreferences p = prefs(context);
        String prefix = appPrefix(pkg, userId);
        p.edit()
                .putInt(prefix + "mode", MODE_CUSTOM)
                .putString(prefix + "lat", Double.toString(point.latitude))
                .putString(prefix + "lon", Double.toString(point.longitude))
                .putString(prefix + "name", name != null ? name : "")
                .putString(prefix + "addr", address != null ? address : "")
                .apply();
        // Also keep legacy prefs updated if user sets location so external scripts stay compatible
        context.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE).edit()
                .putString("lat", Double.toString(point.latitude))
                .putString("lon", Double.toString(point.longitude))
                .apply();
        syncToEngine(context, pkg, userId);
    }

    public static void setAppFollowGlobal(Context context, String pkg, int userId) {
        SharedPreferences p = prefs(context);
        String prefix = appPrefix(pkg, userId);
        p.edit().putInt(prefix + "mode", MODE_GLOBAL).apply();
        syncToEngine(context, pkg, userId);
    }

    public static void setAppRealLocation(Context context, String pkg, int userId) {
        SharedPreferences p = prefs(context);
        String prefix = appPrefix(pkg, userId);
        p.edit().putInt(prefix + "mode", MODE_REAL).apply();
        syncToEngine(context, pkg, userId);
    }

    public static GeoPoint getEffectivePoint(Context context, String pkg, int userId) {
        LocationConfig cfg = getAppConfig(context, pkg, userId);
        if (cfg.mode == MODE_CUSTOM && cfg.point != null) {
            return cfg.point;
        }
        if (cfg.mode == MODE_GLOBAL) {
            LocationConfig global = getGlobalConfig(context);
            if (global.mode == MODE_GLOBAL && global.point != null) {
                return global.point;
            }
        }
        return null;
    }

    public static void syncToEngine(Context context, String pkg, int userId) {
        if (!VirtualCore.get().isStartup() || TextUtils.isEmpty(pkg)) {
            return;
        }
        try {
            LocationConfig cfg = getAppConfig(context, pkg, userId);
            LocationConfig global = getGlobalConfig(context);
            if (cfg.mode == MODE_CUSTOM && cfg.point != null) {
                VLocation vloc = toVLocation(cfg.point);
                VirtualLocationManager.get().setLocation(userId, pkg, vloc);
                VirtualLocationManager.get().setMode(userId, pkg, VirtualLocationManager.MODE_USE_SELF);
            } else if (cfg.mode == MODE_GLOBAL && global.mode == MODE_GLOBAL && global.point != null) {
                VLocation gLoc = toVLocation(global.point);
                VirtualLocationManager.get().setGlobalLocation(gLoc);
                VirtualLocationManager.get().setLocation(userId, pkg, gLoc);
                VirtualLocationManager.get().setMode(userId, pkg, VirtualLocationManager.MODE_USE_GLOBAL);
            } else {
                VirtualLocationManager.get().setMode(userId, pkg, VirtualLocationManager.MODE_CLOSE);
            }
            refreshOneShotLocationClient(context, pkg, userId, cfg, global);
        } catch (Throwable ignored) {
        }
    }

    /** CloudPay keeps a one-shot SDK result after its location client has stopped. */
    private static void refreshOneShotLocationClient(Context context, String pkg, int userId,
                                                     LocationConfig cfg, LocationConfig global) {
        if (!"com.unionpay".equals(pkg)) return;
        LocationConfig effective = cfg.mode == MODE_GLOBAL ? global : cfg;
        String revision = effective.mode == MODE_REAL || effective.point == null ? "real"
                : effective.point.latitude + "," + effective.point.longitude + "|" + effective.address;
        SharedPreferences p = prefs(context);
        String key = appPrefix(pkg, userId) + "sdk_location_revision";
        if (revision.equals(p.getString(key, ""))) return;
        // Restart only this virtual app when its selected location changes, retaining all data.
        // Returning to the same location must not restart an already running app on every launch.
        if (VirtualCore.get().isAppRunning(pkg, userId)) {
            VirtualCore.get().killApp(pkg, userId);
        }
        p.edit().putString(key, revision).apply();
    }

    public static void syncAll(Context context) {
        if (!VirtualCore.get().isStartup()) return;
        try {
            LocationConfig global = getGlobalConfig(context);
            if (global.mode == MODE_GLOBAL && global.point != null) {
                pushGlobalToEngine(global.point);
            }
            List<InstalledAppInfo> apps = VirtualCore.get().getInstalledApps(0);
            if (apps == null) return;
            for (InstalledAppInfo app : apps) {
                int[] users = app.getInstalledUsers();
                if (users == null || users.length == 0) {
                    syncToEngine(context, app.packageName, 0);
                } else {
                    for (int u : users) {
                        syncToEngine(context, app.packageName, u);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void pushGlobalToEngine(GeoPoint point) {
        if (!VirtualCore.get().isStartup() || point == null) return;
        try {
            VirtualLocationManager.get().setGlobalLocation(toVLocation(point));
        } catch (Throwable ignored) {
        }
    }

    public static VLocation toVLocation(GeoPoint point) {
        VLocation vloc = new VLocation();
        vloc.latitude = point.latitude;
        vloc.longitude = point.longitude;
        vloc.accuracy = 8.0f;
        return vloc;
    }

    private static GeoPoint readPoint(SharedPreferences p, String latKey, String lonKey) {
        String lat = p.getString(latKey, null);
        String lon = p.getString(lonKey, null);
        if (TextUtils.isEmpty(lat) || TextUtils.isEmpty(lon)) return null;
        try {
            return GeoPoint.parse(lat, lon);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static List<SavedPlace> getFavorites(Context context) {
        List<SavedPlace> list = new ArrayList<>();
        String raw = prefs(context).getString("favorites_json", null);
        if (raw == null) {
            // Seed helpful default reference landmarks on first launch
            list.add(new SavedPlace("上海虹桥站", "上海市闵行区申贵路1500号", new GeoPoint(31.194080, 121.318910)));
            list.add(new SavedPlace("北京天安门广场", "北京市东城区长安街", new GeoPoint(39.905490, 116.391390)));
            list.add(new SavedPlace("深圳湾科技生态园", "广东省深圳市南山区粤海街道", new GeoPoint(22.531050, 113.951190)));
            saveFavoritesList(context, list);
            return list;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new SavedPlace(
                        o.optString("name", "收藏地点"),
                        o.optString("addr", ""),
                        new GeoPoint(o.getDouble("lat"), o.getDouble("lon"))));
            }
        } catch (JSONException | IllegalArgumentException ignored) {
        }
        // One-time cleanup of the removed legacy default seed landmark for upgraded installs
        SharedPreferences p = prefs(context);
        if (!p.getBoolean("_cleaned_legacy_seed_v1", false)) {
            boolean removed = false;
            for (int i = list.size() - 1; i >= 0; i--) {
                SavedPlace sp = list.get(i);
                if (Math.abs(sp.point.latitude - 29.349956) < 0.0003
                        && Math.abs(sp.point.longitude - 106.527779) < 0.0003) {
                    list.remove(i);
                    removed = true;
                }
            }
            p.edit().putBoolean("_cleaned_legacy_seed_v1", true).apply();
            if (removed) {
                saveFavoritesList(context, list);
            }
        }
        return list;
    }

    public static void addFavorite(Context context, String name, String address, GeoPoint point) {
        List<SavedPlace> current = getFavorites(context);
        String cleanName = (name == null || name.trim().isEmpty()) ? point.formatShort() : name.trim();
        for (int i = current.size() - 1; i >= 0; i--) {
            SavedPlace existing = current.get(i);
            if (existing.name.equals(cleanName)) {
                current.remove(i);
            }
        }
        current.add(0, new SavedPlace(cleanName, address, point));
        while (current.size() > 30) {
            current.remove(current.size() - 1);
        }
        saveFavoritesList(context, current);
    }

    public static boolean isFavorite(Context context, GeoPoint point, String name) {
        if (point == null) return false;
        for (SavedPlace sp : getFavorites(context)) {
            if (!TextUtils.isEmpty(name) && sp.name.equals(name.trim())) {
                return true;
            }
            if (Math.abs(sp.point.latitude - point.latitude) < 0.00025
                    && Math.abs(sp.point.longitude - point.longitude) < 0.00025) {
                return true;
            }
        }
        return false;
    }

    public static boolean removeFavoriteByPointOrName(Context context, GeoPoint point, String name) {
        List<SavedPlace> current = getFavorites(context);
        boolean removed = false;
        for (int i = current.size() - 1; i >= 0; i--) {
            SavedPlace sp = current.get(i);
            boolean sameName = !TextUtils.isEmpty(name) && sp.name.equals(name.trim());
            boolean sameCoord = point != null
                    && Math.abs(sp.point.latitude - point.latitude) < 0.00025
                    && Math.abs(sp.point.longitude - point.longitude) < 0.00025;
            if (sameName || sameCoord) {
                current.remove(i);
                removed = true;
            }
        }
        if (removed) {
            saveFavoritesList(context, current);
        }
        return removed;
    }

    public static void renameFavorite(Context context, int index, String newName) {
        if (TextUtils.isEmpty(newName)) return;
        List<SavedPlace> current = getFavorites(context);
        if (index >= 0 && index < current.size()) {
            SavedPlace old = current.get(index);
            current.set(index, new SavedPlace(newName.trim(), old.address, old.point));
            saveFavoritesList(context, current);
        }
    }

    public static void removeFavorite(Context context, int index) {
        List<SavedPlace> current = getFavorites(context);
        if (index >= 0 && index < current.size()) {
            current.remove(index);
            saveFavoritesList(context, current);
        }
    }

    private static void saveFavoritesList(Context context, List<SavedPlace> list) {
        JSONArray arr = new JSONArray();
        for (SavedPlace sp : list) {
            try {
                arr.put(new JSONObject()
                        .put("name", sp.name)
                        .put("addr", sp.address)
                        .put("lat", sp.point.latitude)
                        .put("lon", sp.point.longitude));
            } catch (JSONException ignored) {
            }
        }
        prefs(context).edit().putString("favorites_json", arr.toString()).apply();
    }
}
