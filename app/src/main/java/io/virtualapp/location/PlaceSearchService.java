package io.virtualapp.location;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Address;
import android.location.Geocoder;
import android.os.Build;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.ConnectionPool;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Pure-Chinese prioritized POI & address search + localized reverse geocoding.
 * Eliminates English-only Photon results for Chinese queries, extracts localized zh-Hans/zh-CN
 * names from Nominatim namedetails + Android Simplified Chinese Geocoder + ArcGIS ZH, and cleans
 * English country/postcode/Pinyin fragments out of displayed addresses.
 */
public final class PlaceSearchService {

    public static final String USER_AGENT = "KongyeLocation/0.9.12 (Android; KongyeLocation)";
    private static final String CACHE_PREF = "kongye_place_search_cache_v7";
    private static final ExecutorService SEARCH_POOL = Executors.newFixedThreadPool(6);

    private static final OkHttpClient SEARCH_HTTP = new OkHttpClient.Builder()
            .connectTimeout(3600, TimeUnit.MILLISECONDS)
            .readTimeout(4200, TimeUnit.MILLISECONDS)
            .connectionPool(new ConnectionPool(4, 2, TimeUnit.MINUTES))
            .build();

    public static final class PlaceItem {
        public final String name;
        public final String address;
        public final GeoPoint point; // Canonical WGS-84

        public PlaceItem(String name, String address, GeoPoint point) {
            this.name = (name == null || name.trim().isEmpty()) ? "选定位置" : name.trim();
            this.address = address != null ? address.trim() : "";
            this.point = point;
        }
    }

    private PlaceSearchService() {
    }

    public static List<PlaceItem> search(final Context context, String rawQuery) throws IOException {
        final String query = rawQuery != null ? rawQuery.trim() : "";
        if (query.isEmpty()) {
            return Collections.emptyList();
        }

        // 1. Direct coordinate pair entry
        GeoPoint parsedPair = GeoPoint.tryParseSmartPair(query);
        if (parsedPair != null) {
            List<PlaceItem> direct = new ArrayList<>();
            if (GeoPoint.usesGcj02Offset(parsedPair.latitude, parsedPair.longitude)) {
                GeoPoint fromGcj = GeoPoint.fromGcj02(parsedPair.latitude, parsedPair.longitude);
                direct.add(new PlaceItem(
                        "坐标点（高德 GCJ-02）",
                        "高德 " + parsedPair.formatExact() + " → GPS " + fromGcj.formatExact(),
                        fromGcj));
            }
            direct.add(new PlaceItem(
                    "坐标点（GPS WGS-84）",
                    "GPS " + parsedPair.formatExact(),
                    parsedPair));
            return direct;
        }

        final boolean chineseQuery = containsChineseChars(query);

        // 2. Check 24-hour local cache
        List<PlaceItem> cached = readCache(context, query);
        if (cached != null && !cached.isEmpty()) {
            return cached;
        }

        List<PlaceItem> merged = new ArrayList<>();

        // 3. Instant local fuzzy match against saved favorites
        for (AppLocationStore.SavedPlace fav : AppLocationStore.getFavorites(context)) {
            if (relevanceScore(query, fav.name, fav.address) >= 68) {
                appendUnique(merged, Collections.singletonList(
                        new PlaceItem(fav.name, fav.address, fav.point)), chineseQuery);
            }
        }

        final String aliasQuery = expandChineseAlias(query);

        // 4. Parallel Chinese-localized search:
        //    (a) Baidu Map public suggestion expansion -> exact Geocoder coordinate resolution
        //    (b) System Geocoder
        //    (c) Nominatim (zh-CN + namedetails)
        //    (d) ArcGIS (ZH)
        CompletableFuture<List<PlaceItem>> suggestTask = CompletableFuture.supplyAsync(() -> {
            if (!chineseQuery) return Collections.emptyList();
            return searchViaBaiduSuggestAndResolve(context, query);
        }, SEARCH_POOL);

        CompletableFuture<List<PlaceItem>> sysTask = CompletableFuture.supplyAsync(() -> {
            List<PlaceItem> list = new ArrayList<>(searchSystemGeocoder(context, query));
            if (aliasQuery != null && list.size() < 2) {
                list.addAll(searchSystemGeocoder(context, aliasQuery));
            }
            return list;
        }, SEARCH_POOL);

        CompletableFuture<List<PlaceItem>> nomTask = CompletableFuture.supplyAsync(() -> {
            List<PlaceItem> list = new ArrayList<>();
            try {
                list.addAll(searchNominatimZh(query));
            } catch (IOException ignored) {
            }
            if (aliasQuery != null) {
                try {
                    list.addAll(searchNominatimZh(aliasQuery));
                } catch (IOException ignored) {
                }
            }
            return list;
        }, SEARCH_POOL);

        CompletableFuture<List<PlaceItem>> arcTask = CompletableFuture.supplyAsync(() -> {
            List<PlaceItem> list = new ArrayList<>();
            try {
                list.addAll(searchArcGisZh(query));
                if (aliasQuery != null && list.size() < 3) {
                    list.addAll(searchArcGisZh(aliasQuery));
                }
            } catch (IOException ignored) {
            }
            return list;
        }, SEARCH_POOL);

        appendUnique(merged, awaitSafe(suggestTask, 4500), chineseQuery);
        appendUnique(merged, awaitSafe(sysTask, 3800), chineseQuery);
        appendUnique(merged, awaitSafe(nomTask, 4200), chineseQuery);
        appendUnique(merged, awaitSafe(arcTask, 4200), chineseQuery);
        checkInterrupted();

        if (!merged.isEmpty()) {
            Collections.sort(merged, (a, b) -> Integer.compare(
                    relevanceScore(query, b.name, b.address),
                    relevanceScore(query, a.name, a.address)));
            if (merged.size() > 15) {
                merged = new ArrayList<>(merged.subList(0, 15));
            }
            writeCache(context, query, merged);
            return merged;
        }
        return Collections.emptyList();
    }

    private static final class SuggestCandidate {
        final String city;
        final String district;
        final String poiName;

        SuggestCandidate(String city, String district, String poiName) {
            this.city = city;
            this.district = district;
            this.poiName = poiName;
        }

        String fullQuery() {
            StringBuilder sb = new StringBuilder();
            if (!city.isEmpty()) sb.append(city);
            if (!district.isEmpty() && !district.equals(city)) sb.append(district);
            sb.append(poiName);
            return sb.toString();
        }

        String areaLabel() {
            if (!city.isEmpty() && !district.isEmpty() && !district.equals(city)) {
                return city + district;
            }
            return !city.isEmpty() ? city : district;
        }
    }

    private static List<PlaceItem> searchViaBaiduSuggestAndResolve(Context context, String query) {
        List<SuggestCandidate> suggestions = fetchBaiduSuggestions(query);
        if (suggestions.isEmpty()) return Collections.emptyList();

        // Sort suggestions so exact matches and full-substring matches come first
        Collections.sort(suggestions, (a, b) -> Integer.compare(
                relevanceScore(query, b.poiName, b.areaLabel()),
                relevanceScore(query, a.poiName, a.areaLabel())));

        // Pick up to 6 distinct base POI candidates (skip redundant sub-gates like "-南门" / "-1栋")
        List<SuggestCandidate> picked = new ArrayList<>();
        LinkedHashSet<String> seenKeys = new LinkedHashSet<>();
        for (SuggestCandidate s : suggestions) {
            if (picked.size() >= 6) break;
            String baseName = s.poiName;
            int dash = baseName.indexOf('-');
            if (dash > 1) {
                String parent = baseName.substring(0, dash);
                if (seenKeys.contains(s.city + "|" + parent)) {
                    continue;
                }
            }
            String key = s.city + "|" + s.poiName;
            if (seenKeys.add(key)) {
                picked.add(s);
            }
        }

        List<CompletableFuture<PlaceItem>> resolvers = new ArrayList<>();
        for (final SuggestCandidate cand : picked) {
            resolvers.add(CompletableFuture.supplyAsync(() -> resolveSuggestion(context, cand), SEARCH_POOL));
        }

        List<PlaceItem> resolved = new ArrayList<>();
        for (CompletableFuture<PlaceItem> f : resolvers) {
            try {
                PlaceItem item = f.get(3200, TimeUnit.MILLISECONDS);
                if (item != null) {
                    resolved.add(item);
                }
            } catch (Throwable ignored) {
                f.cancel(true);
            }
        }
        return resolved;
    }

    private static List<SuggestCandidate> fetchBaiduSuggestions(String query) {
        List<SuggestCandidate> out = new ArrayList<>();
        try {
            String url = "https://map.baidu.com/su?wd=" + URLEncoder.encode(query, "UTF-8")
                    + "&cid=1&type=0&newmap=1&from=webmap";
            String body = httpGet(url);
            JSONObject obj = new JSONObject(body);
            JSONArray arr = obj.optJSONArray("s");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                String raw = arr.optString(i, "");
                if (raw.isEmpty()) continue;
                String[] parts = raw.split("\\$", -1);
                if (parts.length < 4) continue;
                String city = parts[0].trim();
                String district = parts[1].trim();
                String poi = parts[3].trim();
                if (poi.isEmpty() || !containsChineseChars(poi)) continue;
                out.add(new SuggestCandidate(city, district, poi));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static PlaceItem resolveSuggestion(Context context, SuggestCandidate cand) {
        String fullQ = cand.fullQuery();
        String area = cand.areaLabel();

        // 1. Try System Geocoder with full "city + district + poiName"
        List<PlaceItem> sysFull = searchSystemGeocoder(context, fullQ);
        PlaceItem best = pickClosestMatch(sysFull, cand.poiName, area);
        if (best != null) {
            String addr = !best.address.isEmpty() ? best.address : area;
            return new PlaceItem(cand.poiName, addr, best.point);
        }

        // 2. Try System Geocoder with plain poiName (if more specific than short query)
        if (cand.poiName.length() >= 4) {
            List<PlaceItem> sysPlain = searchSystemGeocoder(context, cand.poiName);
            PlaceItem plainBest = pickClosestMatch(sysPlain, cand.poiName, area);
            if (plainBest != null) {
                String addr = !plainBest.address.isEmpty() ? plainBest.address : area;
                return new PlaceItem(cand.poiName, addr, plainBest.point);
            }
        }

        // 3. Fallback to Nominatim with full qualified name
        try {
            List<PlaceItem> nom = searchNominatimZh(fullQ);
            if (!nom.isEmpty()) {
                PlaceItem first = nom.get(0);
                String addr = !first.address.isEmpty() ? first.address : area;
                return new PlaceItem(cand.poiName, addr, first.point);
            }
        } catch (IOException ignored) {
        }

        // 4. Last-resort fallback to ArcGIS ZH when device Geocoder & Nominatim both miss
        try {
            List<PlaceItem> arc = searchArcGisZh(fullQ);
            if (!arc.isEmpty()) {
                PlaceItem first = arc.get(0);
                String addr = !first.address.isEmpty() ? first.address : area;
                return new PlaceItem(cand.poiName, addr, first.point);
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    private static PlaceItem pickClosestMatch(List<PlaceItem> list, String targetPoi, String targetArea) {
        if (list == null || list.isEmpty()) return null;
        PlaceItem best = null;
        int bestScore = Integer.MIN_VALUE;
        for (PlaceItem item : list) {
            if (item == null) continue;
            int sc = relevanceScore(targetPoi, item.name, item.address);
            if (!targetArea.isEmpty() && item.address != null) {
                String cityPrefix = targetArea.length() >= 2 ? targetArea.substring(0, 2) : targetArea;
                if (item.address.contains(cityPrefix)) {
                    sc += 45;
                }
            }
            if (sc > bestScore) {
                bestScore = sc;
                best = item;
            }
        }
        return best;
    }

    private static String expandChineseAlias(String q) {
        if (q.endsWith("学院") && !q.endsWith("职业学院") && !q.contains("大学") && q.length() >= 5) {
            return q.substring(0, q.length() - 2) + "职业学院";
        }
        if (q.endsWith("职院") && q.length() >= 4) {
            return q.substring(0, q.length() - 2) + "职业学院";
        }
        return null;
    }

    private static List<PlaceItem> awaitSafe(CompletableFuture<List<PlaceItem>> future, long timeoutMs) {
        try {
            List<PlaceItem> res = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            return res != null ? res : Collections.emptyList();
        } catch (Throwable e) {
            future.cancel(true);
            return Collections.emptyList();
        }
    }

    public static PlaceItem reverseGeocode(Context context, GeoPoint wgsPoint) {
        if (wgsPoint == null) return null;
        boolean inChina = GeoPoint.usesGcj02Offset(wgsPoint.latitude, wgsPoint.longitude);

        PlaceItem sys = reverseSystemGeocoder(context, wgsPoint);
        if (sys != null && (!inChina || containsChineseChars(sys.name))) {
            return sys;
        }
        try {
            PlaceItem nom = reverseNominatimZh(wgsPoint);
            if (nom != null && (!inChina || containsChineseChars(nom.name))) {
                return nom;
            }
        } catch (IOException ignored) {
        }
        return new PlaceItem("地图选点", "高德坐标 " + wgsPoint.formatGcj02Exact(), wgsPoint);
    }

    public static boolean containsChineseChars(String text) {
        if (TextUtils.isEmpty(text)) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return true;
        }
        return false;
    }

    /**
     * Strips English/Pinyin/postcode clutter (such as "China", "Chongqing", "401320") from
     * comma/dot-separated address strings when displaying Chinese places.
     */
    private static String sanitizeChineseAddress(String rawAddr, String mainName) {
        if (TextUtils.isEmpty(rawAddr)) return "";
        String normalized = rawAddr
                .replace("中华人民共和国", "")
                .replace("People's Republic of China", "")
                .replace("China", "");
        String[] tokens = normalized.split("[,，·/]+");
        LinkedHashSet<String> cleanParts = new LinkedHashSet<>();
        for (String t : tokens) {
            String s = t.trim();
            if (s.isEmpty() || s.equals(mainName) || "中国".equals(s)) continue;
            // Skip pure postal codes (5-6 digits)
            if (s.matches("^\\d{5,6}$")) continue;
            // If rawAddr has Chinese, drop pure ASCII English/Pinyin tokens (e.g. "Banan District")
            if (containsChineseChars(rawAddr) && !containsChineseChars(s) && s.matches("^[A-Za-z0-9\\s.'-]+$")) {
                continue;
            }
            cleanParts.add(s);
        }
        return TextUtils.join(" · ", cleanParts);
    }

    /**
     * Cleans bilingual POI names like "上海虹桥站 Shanghai Hongqiao Railway Station" -> "上海虹桥站".
     */
    private static String sanitizeChineseName(String rawName) {
        if (TextUtils.isEmpty(rawName)) return "";
        String s = rawName.trim();
        if (!containsChineseChars(s)) return s;
        // Remove trailing English translation in parentheses or after space if >5 ASCII letters
        s = s.replaceAll("\\s*\\([A-Za-z0-9\\s.,'&-]{4,}\\)$", "").trim();
        s = s.replaceAll("\\s+[A-Za-z][A-Za-z\\s.'&-]{5,}$", "").trim();
        return s;
    }

    private static int relevanceScore(String query, String name, String addr) {
        String q = query.toLowerCase(Locale.ROOT).trim();
        String n = (name != null ? name : "").toLowerCase(Locale.ROOT).trim();
        String a = (addr != null ? addr : "").toLowerCase(Locale.ROOT).trim();
        String full = n + " " + a;
        int bonus = containsChineseChars(name) ? 14 : -25;

        // Tier 1: Exact name match (e.g. "花漾四季" == "花漾四季")
        if (n.equals(q)) {
            return 260 + bonus;
        }
        // Tier 2: Full contiguous query inside POI name (e.g. "隆鑫花漾四季" contains "花漾四季")
        if (n.contains(q)) {
            int extraChars = Math.max(0, n.length() - q.length());
            int tightness = Math.max(0, 24 - extraChars * 2);
            return 205 + tightness + bonus;
        }
        // Tier 2b: Full contiguous query inside full address
        if (a.contains(q)) {
            return 175 + bonus;
        }

        // Tier 3: Compute longest contiguous common substring & character coverage
        int lcs = longestCommonSubstringLen(q, n);
        int inOrderInName = 0;
        int searchFrom = 0;
        int matchedChars = 0;
        for (int i = 0; i < q.length(); i++) {
            char c = q.charAt(i);
            if (Character.isWhitespace(c)) continue;
            int idx = n.indexOf(c, searchFrom);
            if (idx >= 0) {
                inOrderInName++;
                searchFrom = idx + 1;
            }
            if (n.indexOf(c) >= 0) {
                matchedChars += 2;
            } else if (full.indexOf(c) >= 0) {
                matchedChars += 1;
            }
        }
        if (q.length() >= 3 && inOrderInName == q.length()) {
            return 155 + lcs * 6 + bonus;
        }
        int maxPossible = Math.max(1, q.length() * 2);
        int score = (matchedChars * 75) / maxPossible + lcs * 12 + inOrderInName * 4 + bonus;

        // Heavily penalize truncated short partial matches (e.g. "花漾" when user searched "花漾四季")
        if (q.length() >= 4 && n.length() <= q.length() / 2) {
            score -= 55;
        } else if (q.length() >= 3 && n.length() < q.length() && lcs < q.length()) {
            score -= 28;
        }
        return score;
    }

    private static int longestCommonSubstringLen(String s1, String s2) {
        if (s1.isEmpty() || s2.isEmpty()) return 0;
        int m = s1.length();
        int n = s2.length();
        int[] prev = new int[n + 1];
        int best = 0;
        for (int i = 1; i <= m; i++) {
            int[] curr = new int[n + 1];
            char c1 = s1.charAt(i - 1);
            for (int j = 1; j <= n; j++) {
                if (c1 == s2.charAt(j - 1)) {
                    curr[j] = prev[j - 1] + 1;
                    if (curr[j] > best) best = curr[j];
                }
            }
            prev = curr;
        }
        return best;
    }

    private static void appendUnique(List<PlaceItem> target, List<PlaceItem> additions, boolean requireChinese) {
        for (PlaceItem candidate : additions) {
            if (candidate == null) continue;
            String cleanName = sanitizeChineseName(candidate.name);
            if (requireChinese && !containsChineseChars(cleanName)) {
                // Skip purely English/Pinyin entries when user searched in Chinese
                continue;
            }
            String cleanAddr = requireChinese
                    ? sanitizeChineseAddress(candidate.address, cleanName)
                    : candidate.address;
            PlaceItem localized = new PlaceItem(cleanName, cleanAddr, candidate.point);

            boolean duplicate = false;
            for (PlaceItem existing : target) {
                double dLat = Math.abs(existing.point.latitude - localized.point.latitude);
                double dLon = Math.abs(existing.point.longitude - localized.point.longitude);
                if (dLat < 0.0015 && dLon < 0.0015 && existing.name.equals(localized.name)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate && target.size() < 28) {
                target.add(localized);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static List<PlaceItem> searchSystemGeocoder(Context context, String query) {
        List<PlaceItem> list = new ArrayList<>();
        if (!Geocoder.isPresent()) return list;
        try {
            Geocoder coder = new Geocoder(context, Locale.SIMPLIFIED_CHINESE);
            Future<List<Address>> task;
            if (Build.VERSION.SDK_INT >= 33) {
                CompletableFuture<List<Address>> future = new CompletableFuture<>();
                coder.getFromLocationName(query, 8, new Geocoder.GeocodeListener() {
                    @Override public void onGeocode(List<Address> addresses) { future.complete(addresses); }
                    @Override public void onError(String errorMessage) { future.complete(Collections.emptyList()); }
                });
                task = future;
            } else {
                task = SEARCH_POOL.submit(() -> coder.getFromLocationName(query, 8));
            }
            List<Address> addrs = task.get(3500, TimeUnit.MILLISECONDS);
            if (addrs != null) {
                boolean isGmsGeocoder = isLikelyGmsGeocoder(context);
                for (Address a : addrs) {
                    if (!a.hasLatitude() || !a.hasLongitude()) continue;
                    double lat = a.getLatitude();
                    double lon = a.getLongitude();
                    GeoPoint wgsPoint = (isGmsGeocoder && GeoPoint.usesGcj02Offset(lat, lon))
                            ? GeoPoint.fromGcj02(lat, lon)
                            : new GeoPoint(lat, lon);
                    String line = a.getMaxAddressLineIndex() >= 0 ? a.getAddressLine(0) : "";
                    String name = a.getFeatureName();
                    if (TextUtils.isEmpty(name) || name.matches("^\\d+$")) {
                        name = !line.isEmpty() ? line : query;
                    }
                    list.add(new PlaceItem(name, line, wgsPoint));
                }
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    private static boolean isLikelyGmsGeocoder(Context context) {
        try {
            context.getPackageManager().getPackageInfo("com.google.android.gms", 0);
            String brand = Build.MANUFACTURER != null ? Build.MANUFACTURER.toLowerCase(Locale.ROOT) : "";
            return brand.contains("sony") || brand.contains("google") || brand.contains("samsung") || brand.contains("motorola");
        } catch (Throwable e) {
            return false;
        }
    }

    private static List<PlaceItem> searchNominatimZh(String query) throws IOException {
        String url = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&namedetails=1&limit=10&accept-language=zh-CN,zh&q="
                + URLEncoder.encode(query, "UTF-8");
        String body = httpGet(url);
        List<PlaceItem> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(body);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                double lat = Double.parseDouble(o.getString("lat"));
                double lon = Double.parseDouble(o.getString("lon"));
                String name = extractBestChineseName(o, query);
                String structuredAddr = buildStructuredChineseAddress(o.optJSONObject("address"), o.optString("display_name", ""), name);
                list.add(new PlaceItem(name, structuredAddr, new GeoPoint(lat, lon)));
            }
        } catch (JSONException | RuntimeException e) {
            throw new IOException("Nominatim parse error", e);
        }
        return list;
    }

    private static String extractBestChineseName(JSONObject nomObj, String fallbackQuery) {
        JSONObject nd = nomObj.optJSONObject("namedetails");
        if (nd != null) {
            for (String key : new String[]{"name:zh-Hans", "name:zh-CN", "name:zh", "short_name:zh", "official_name:zh"}) {
                String v = nd.optString(key, "").trim();
                if (!v.isEmpty() && containsChineseChars(v)) {
                    return v;
                }
            }
        }
        String rawName = nomObj.optString("name", "").trim();
        if (containsChineseChars(rawName)) {
            return rawName;
        }
        String display = nomObj.optString("display_name", "");
        int comma = display.indexOf(',');
        String firstSeg = (comma > 0 ? display.substring(0, comma) : display).trim();
        if (!firstSeg.isEmpty()) return firstSeg;
        return !rawName.isEmpty() ? rawName : fallbackQuery;
    }

    private static String buildStructuredChineseAddress(JSONObject addrObj, String displayFallback, String mainName) {
        if (addrObj != null) {
            LinkedHashSet<String> parts = new LinkedHashSet<>();
            for (String key : new String[]{"state", "province", "city", "county", "city_district", "suburb", "town", "road", "neighbourhood", "house_number"}) {
                String val = addrObj.optString(key, "").trim();
                if (!val.isEmpty() && !val.equals(mainName) && containsChineseChars(val)) {
                    parts.add(val);
                }
            }
            if (!parts.isEmpty()) {
                return String.join("", parts);
            }
        }
        return sanitizeChineseAddress(displayFallback, mainName);
    }

    private static List<PlaceItem> searchArcGisZh(String query) throws IOException {
        String url = "https://geocode.arcgis.com/arcgis/rest/services/World/GeocodeServer/findAddressCandidates"
                + "?f=json&maxLocations=8&langCode=ZH&outFields=PlaceName,Place_addr,LongLabel,City,Region,Subregion&SingleLine="
                + URLEncoder.encode(query, "UTF-8");
        String body = httpGet(url);
        List<PlaceItem> list = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(body);
            JSONArray candidates = root.optJSONArray("candidates");
            if (candidates == null) return list;
            for (int i = 0; i < candidates.length(); i++) {
                JSONObject c = candidates.getJSONObject(i);
                JSONObject loc = c.getJSONObject("location");
                double lon = loc.getDouble("x");
                double lat = loc.getDouble("y");
                JSONObject attr = c.optJSONObject("attributes");
                String name = attr != null ? attr.optString("PlaceName", "") : "";
                String addr = attr != null ? attr.optString("Place_addr", "") : "";
                if (TextUtils.isEmpty(addr) && attr != null) {
                    addr = attr.optString("LongLabel", "");
                }
                if (TextUtils.isEmpty(addr)) {
                    addr = c.optString("address", "");
                }
                if (TextUtils.isEmpty(name)) {
                    name = !TextUtils.isEmpty(addr) ? addr : query;
                }
                list.add(new PlaceItem(name, addr, new GeoPoint(lat, lon)));
            }
        } catch (JSONException | RuntimeException e) {
            throw new IOException("ArcGIS parse error", e);
        }
        return list;
    }

    @SuppressWarnings("deprecation")
    private static PlaceItem reverseSystemGeocoder(Context context, GeoPoint pt) {
        if (!Geocoder.isPresent()) return null;
        try {
            Geocoder coder = new Geocoder(context, Locale.SIMPLIFIED_CHINESE);
            double queryLat = pt.latitude;
            double queryLon = pt.longitude;
            if (isLikelyGmsGeocoder(context) && GeoPoint.usesGcj02Offset(queryLat, queryLon)) {
                double[] gcj = pt.toGcj02();
                queryLat = gcj[0];
                queryLon = gcj[1];
            }
            List<Address> list = coder.getFromLocation(queryLat, queryLon, 1);
            if (list != null && !list.isEmpty()) {
                Address a = list.get(0);
                String full = a.getMaxAddressLineIndex() >= 0 ? a.getAddressLine(0) : "";
                String name = a.getFeatureName();
                if (TextUtils.isEmpty(name) || name.matches("^\\d+$")) name = a.getThoroughfare();
                if (TextUtils.isEmpty(name)) name = a.getSubLocality();
                if (TextUtils.isEmpty(name)) name = full;
                if (!TextUtils.isEmpty(name)) {
                    return new PlaceItem(sanitizeChineseName(name), sanitizeChineseAddress(full, name), pt);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static PlaceItem reverseNominatimZh(GeoPoint pt) throws IOException {
        String url = String.format(Locale.US,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&namedetails=1&addressdetails=1&accept-language=zh-CN,zh&lat=%.6f&lon=%.6f",
                pt.latitude, pt.longitude);
        String body = httpGet(url);
        try {
            JSONObject o = new JSONObject(body);
            String name = extractBestChineseName(o, "");
            JSONObject addrObj = o.optJSONObject("address");
            if ((TextUtils.isEmpty(name) || !containsChineseChars(name)) && addrObj != null) {
                for (String k : new String[]{"amenity", "building", "shop", "tourism", "road", "neighbourhood", "suburb", "city_district"}) {
                    String candidate = addrObj.optString(k, "");
                    if (!TextUtils.isEmpty(candidate) && containsChineseChars(candidate)) {
                        name = candidate;
                        break;
                    }
                }
            }
            if (TextUtils.isEmpty(name)) return null;
            String addr = buildStructuredChineseAddress(addrObj, o.optString("display_name", ""), name);
            return new PlaceItem(sanitizeChineseName(name), addr, pt);
        } catch (JSONException e) {
            return null;
        }
    }

    private static String httpGet(String urlStr) throws IOException {
        Request req = new Request.Builder()
                .url(urlStr)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Accept-Language", "zh-CN,zh;q=0.95")
                .build();
        try (Response resp = SEARCH_HTTP.newCall(req).execute()) {
            if (!resp.isSuccessful()) {
                throw new IOException("HTTP " + resp.code());
            }
            ResponseBody body = resp.body();
            if (body == null) return "";
            return body.string();
        }
    }

    private static void checkInterrupted() throws IOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new IOException("搜索已取消");
        }
    }

    private static List<PlaceItem> readCache(Context context, String query) {
        try {
            String raw = context.getSharedPreferences(CACHE_PREF, Context.MODE_PRIVATE).getString(query, null);
            if (raw == null) return null;
            JSONObject obj = new JSONObject(raw);
            if (System.currentTimeMillis() - obj.getLong("t") > 86400_000L) return null;
            JSONArray arr = obj.getJSONArray("items");
            List<PlaceItem> res = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.getJSONObject(i);
                res.add(new PlaceItem(
                        it.getString("n"),
                        it.optString("a", ""),
                        new GeoPoint(it.getDouble("lat"), it.getDouble("lon"))));
            }
            return res;
        } catch (Throwable e) {
            return null;
        }
    }

    private static void writeCache(Context context, String query, List<PlaceItem> items) {
        try {
            JSONArray arr = new JSONArray();
            for (PlaceItem it : items) {
                arr.put(new JSONObject()
                        .put("n", it.name)
                        .put("a", it.address)
                        .put("lat", it.point.latitude)
                        .put("lon", it.point.longitude));
            }
            SharedPreferences prefs = context.getSharedPreferences(CACHE_PREF, Context.MODE_PRIVATE);
            SharedPreferences.Editor ed = prefs.edit();
            if (prefs.getAll().size() >= 80) {
                ed.clear();
            }
            ed.putString(query, new JSONObject()
                    .put("t", System.currentTimeMillis())
                    .put("items", arr).toString()).apply();
        } catch (Throwable ignored) {
        }
    }
}
