package io.virtualapp.clicker;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** One atomic preferences document for the draft and all named profiles. No session data. */
final class ClickerStore {
    static final String PREFS = "kongye_clicker_v1";
    static final int MAX_PROFILES = 32;
    private static final String DOCUMENT = "profiles";
    private final SharedPreferences preferences;

    ClickerStore(Context context) { this(context, PREFS); }

    /** Private test namespace keeps persistence checks out of the real module's data. */
    ClickerStore(Context context, String preferencesName) {
        Context application = context == null ? null : context.getApplicationContext();
        Context owner = application != null ? application : context;
        if (owner == null) throw new IllegalArgumentException("Missing clicker store context");
        preferences = owner.getSharedPreferences(preferencesName, Context.MODE_PRIVATE);
    }

    boolean enabled() { return preferences.getBoolean("enabled", false); }
    boolean hidden() { return preferences.getBoolean("hidden", false); }
    ClickerBackend backend() { return ClickerBackend.from(preferences.getString("backend", null)); }
    ClickerAppearance appearance() {
        return ClickerAppearance.from(preferences.getString("appearance_surface", null),
                preferences.getString("appearance_accent", null));
    }
    void appearance(ClickerAppearance appearance) {
        if (appearance == null) throw new IllegalArgumentException("Missing clicker appearance");
        requireSaved(preferences.edit().putString("appearance_surface", appearance.surface.key)
                .putString("appearance_accent", appearance.accent.key).commit());
    }
    void backend(ClickerBackend backend) {
        if (backend == null) throw new IllegalArgumentException("Missing clicker backend");
        requireSaved(preferences.edit().putString("backend", backend.key).commit());
    }

    void enabled(boolean enabled) {
        SharedPreferences.Editor edit = preferences.edit().putBoolean("enabled", enabled);
        if (enabled && !enabled()) edit.putBoolean("hidden", false);
        requireSaved(edit.commit());
    }

    void hidden(boolean hidden) { requireSaved(preferences.edit().putBoolean("hidden", hidden).commit()); }

    synchronized ClickerProfile current() { return read().current; }

    synchronized List<ClickerProfile> profiles() {
        return Collections.unmodifiableList(new ArrayList<>(read().profiles));
    }

    synchronized void current(ClickerProfile profile) {
        if (profile == null) throw new IllegalArgumentException("Missing profile");
        Data data = read();
        data.current = profile;
        if (!profile.id.isEmpty() && find(data, profile.id) == null) data.current = profile.identified("", "");
        write(data);
    }

    synchronized ClickerProfile save(String name) {
        Data data = read();
        name = uniqueName(data, name, null);
        if (data.profiles.size() >= MAX_PROFILES) throw new IllegalStateException("At most 32 profiles");
        ClickerProfile saved = data.current.identified(UUID.randomUUID().toString(), name);
        data.profiles.add(saved);
        data.current = saved;
        write(data);
        return saved;
    }

    /** Update the named current plan, or save a new plan when the draft is unnamed. */
    synchronized ClickerProfile applyAndSave(ClickerProfile edited, String name, boolean saveAsNew) {
        if (edited == null) throw new IllegalArgumentException("Missing profile");
        Data data = read();
        if (!saveAsNew && !data.current.id.isEmpty()) {
            ClickerProfile old = find(data, data.current.id);
            if (old == null) throw new IllegalStateException("Current profile no longer exists");
            String validated = uniqueName(data, name, old.id);
            ClickerProfile updated = edited.identified(old.id, validated);
            data.profiles.set(data.profiles.indexOf(old), updated);
            data.current = updated;
            write(data);
            return updated;
        }
        if (data.profiles.size() >= MAX_PROFILES) throw new IllegalStateException("At most 32 profiles");
        String validated = uniqueName(data, name, null);
        ClickerProfile saved = edited.identified("", "").identified(UUID.randomUUID().toString(), validated);
        data.profiles.add(saved);
        data.current = saved;
        write(data);
        return saved;
    }

    synchronized boolean load(String id) {
        Data data = read();
        ClickerProfile profile = find(data, id);
        if (profile == null) return false;
        data.current = profile;
        write(data);
        return true;
    }

    synchronized boolean rename(String id, String newName) {
        Data data = read();
        ClickerProfile old = find(data, id);
        if (old == null) return false;
        String name = uniqueName(data, newName, id);
        data.profiles.set(data.profiles.indexOf(old), old.identified(id, name));
        if (data.current.id.equals(id)) data.current = data.current.identified(id, name);
        write(data);
        return true;
    }

    synchronized boolean delete(String id) {
        Data data = read();
        ClickerProfile old = find(data, id);
        if (old == null) return false;
        data.profiles.remove(old);
        if (data.current.id.equals(id)) data.current = data.current.identified("", "");
        write(data);
        return true;
    }

    int[] panel(int width, int height, int rotation) {
        if (preferences.getInt("panel_width", 0) != width
                || preferences.getInt("panel_height", 0) != height
                || preferences.getInt("panel_rotation", -1) != rotation) return null;
        return new int[]{preferences.getInt("panel_x", 0), preferences.getInt("panel_y", 0)};
    }

    void panel(int x, int y, int width, int height, int rotation) {
        requireSaved(preferences.edit().putInt("panel_x", x).putInt("panel_y", y)
                .putInt("panel_width", width).putInt("panel_height", height)
                .putInt("panel_rotation", rotation).commit());
    }

    private Data read() {
        String encoded = preferences.getString(DOCUMENT, null);
        if (encoded == null) return new Data();
        try {
            if (encoded.length() > 131_072) throw new JSONException("Oversize profile document");
            JSONObject root = new JSONObject(encoded);
            int version = integer(root, "version");
            if (version != 1 && version != 2 && version != 3 && version != 4) throw new JSONException("Unknown profile version");
            Data data = new Data();
            data.current = decode(root.getJSONObject("current"), version);
            JSONArray array = root.getJSONArray("saved");
            if (array.length() > MAX_PROFILES) throw new JSONException("Too many profiles");
            Set<String> ids = new HashSet<>();
            Set<String> names = new HashSet<>();
            for (int i = 0; i < array.length(); i++) {
                ClickerProfile profile = decode(array.getJSONObject(i), version);
                if (profile.id.isEmpty() || !ids.add(profile.id)
                        || !names.add(profile.name.toLowerCase(Locale.ROOT))) throw new JSONException("Duplicate identity");
                data.profiles.add(profile);
            }
            if (!data.current.id.isEmpty() && find(data, data.current.id) == null) {
                throw new JSONException("Current profile does not exist");
            }
            return data;
        } catch (JSONException | IllegalArgumentException invalid) {
            // Do not silently overwrite damaged plans with defaults.
            throw new IllegalStateException("Invalid clicker profile document", invalid);
        }
    }

    private void write(Data data) {
        try {
            JSONArray saved = new JSONArray();
            for (ClickerProfile profile : data.profiles) saved.put(encode(profile));
            JSONObject root = new JSONObject().put("version", 4).put("current", encode(data.current)).put("saved", saved);
            requireSaved(preferences.edit().putString(DOCUMENT, root.toString()).commit());
        } catch (JSONException impossible) {
            throw new IllegalStateException("Could not encode clicker profile", impossible);
        }
    }

    private static ClickerProfile find(Data data, String id) {
        if (id == null) return null;
        for (ClickerProfile profile : data.profiles) if (profile.id.equals(id)) return profile;
        return null;
    }

    private static String uniqueName(Data data, String requested, String exceptId) {
        String name = ClickerProfile.validateName(requested);
        for (ClickerProfile profile : data.profiles) {
            if (!profile.id.equals(exceptId) && profile.name.equalsIgnoreCase(name)) {
                throw new IllegalArgumentException("A profile already has this name");
            }
        }
        return name;
    }

    private static JSONObject encode(ClickerProfile p) throws JSONException {
        JSONArray points = new JSONArray();
        for (ClickerPoint point : p.points) {
            JSONObject encodedPoint = new JSONObject().put("x", point.x).put("y", point.y)
                    .put("width", point.screenWidth).put("height", point.screenHeight).put("rotation", point.rotation);
            if (point.pressDurationMs != null) encodedPoint.put("pressDurationMs", point.pressDurationMs);
            if (point.intervalMs != null) encodedPoint.put("intervalMs", point.intervalMs);
            if (point.offsetRadiusPx != null) encodedPoint.put("radiusPx", point.offsetRadiusPx);
            points.put(encodedPoint);
        }
        return new JSONObject().put("id", p.id).put("name", p.name).put("pressDurationMs", p.pressDurationMs)
                .put("intervalMs", p.intervalMs)
                .put("count", p.clickCount).put("radiusPx", p.offsetRadiusPx).put("x", p.x).put("y", p.y)
                .put("width", p.screenWidth).put("height", p.screenHeight).put("rotation", p.rotation).put("points", points);
    }

    private static ClickerProfile decode(JSONObject object, int version) throws JSONException {
        Object id = object.get("id");
        Object name = object.get("name");
        if (!(id instanceof String) || !(name instanceof String)) throw new JSONException("Identity is not a string");
        int press = version >= 3 ? integer(object, "pressDurationMs") : ClickerProfile.MIN_PRESS_MS;
        int interval = integer(object, "intervalMs"), count = integer(object, "count"), radius = integer(object, "radiusPx");
        if (version == 1) {
            float x = decimal(object, "x"), y = decimal(object, "y");
            int width = integer(object, "width"), height = integer(object, "height"), rotation = integer(object, "rotation");
            List<ClickerPoint> legacy = (x == -1f && y == -1f && width == 0 && height == 0 && rotation == -1)
                    ? Collections.<ClickerPoint>emptyList()
                    : Collections.singletonList(new ClickerPoint(x, y, width, height, rotation));
            return new ClickerProfile((String) id, (String) name, press, interval, count, radius, legacy);
        }
        JSONArray encoded = object.getJSONArray("points");
        if (encoded.length() > ClickerProfile.MAX_POINTS) throw new JSONException("Too many click points");
        List<ClickerPoint> points = new ArrayList<>();
        for (int i = 0; i < encoded.length(); i++) {
            JSONObject point = encoded.getJSONObject(i);
            Integer pointPress = version >= 4 ? optionalInteger(point, "pressDurationMs") : null;
            Integer pointInterval = version >= 4 ? optionalInteger(point, "intervalMs") : null;
            Integer pointRadius = version >= 4 ? optionalInteger(point, "radiusPx") : null;
            points.add(new ClickerPoint(decimal(point, "x"), decimal(point, "y"), integer(point, "width"),
                    integer(point, "height"), integer(point, "rotation"), pointPress, pointInterval, pointRadius));
        }
        return new ClickerProfile((String) id, (String) name, press, interval, count, radius, points);
    }

    private static int integer(JSONObject object, String key) throws JSONException {
        Object value = object.get(key);
        if (!(value instanceof Number)) throw new JSONException("Not a number: " + key);
        double number = ((Number) value).doubleValue();
        if (Double.isNaN(number) || Double.isInfinite(number) || number != Math.rint(number)
                || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) throw new JSONException("Not an integer: " + key);
        return (int) number;
    }

    private static Integer optionalInteger(JSONObject object, String key) throws JSONException {
        if (!object.has(key) || object.isNull(key)) return null;
        return integer(object, key);
    }

    private static float decimal(JSONObject object, String key) throws JSONException {
        Object value = object.get(key);
        if (!(value instanceof Number)) throw new JSONException("Not a number: " + key);
        double number = ((Number) value).doubleValue();
        float result = (float) number;
        if (Double.isNaN(number) || Double.isInfinite(number) || !ClickerProfile.finite(result)) {
            throw new JSONException("Invalid coordinate");
        }
        return result;
    }

    private static void requireSaved(boolean saved) {
        if (!saved) throw new IllegalStateException("Clicker preferences could not be saved");
    }

    private static final class Data {
        ClickerProfile current = ClickerProfile.defaults();
        final List<ClickerProfile> profiles = new ArrayList<>();
    }
}
