package io.virtualapp.location;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Immutable WGS-84 coordinate with exact Krasovsky-1940 GCJ-02 <-> WGS-84 conversion
 * and Web Mercator projection helpers for Gaode & OpenStreetMap tiles.
 */
public final class GeoPoint {

    private static final double MAX_MERCATOR_LAT = 85.0511287798066;
    private static final double KRASOVSKY_A = 6378245.0;
    private static final double KRASOVSKY_EE = 0.00669342162296594323;
    private static final Pattern COORD_PAIR = Pattern.compile(
            "^\\s*([+-]?\\d+(?:\\.\\d+)?)\\s*[,，\\s/]+\\s*([+-]?\\d+(?:\\.\\d+)?)\\s*$");

    public final double latitude;
    public final double longitude;

    public GeoPoint(double latitude, double longitude) {
        if (!Double.isFinite(latitude) || latitude < -90.0 || latitude > 90.0) {
            throw new IllegalArgumentException("纬度应在 -90 至 90 之间");
        }
        if (!Double.isFinite(longitude) || longitude < -180.0 || longitude > 180.0) {
            throw new IllegalArgumentException("经度应在 -180 至 180 之间");
        }
        this.latitude = latitude;
        this.longitude = longitude;
    }

    public static GeoPoint parse(String latText, String lonText) {
        if (latText == null || lonText == null
                || latText.trim().isEmpty() || lonText.trim().isEmpty()) {
            throw new IllegalArgumentException("请填写完整的纬度和经度");
        }
        try {
            return new GeoPoint(
                    Double.parseDouble(latText.trim()),
                    Double.parseDouble(lonText.trim()));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("坐标格式不正确，请输入十进制度数");
        }
    }

    /**
     * Parses user-typed "lat, lon" or "lon, lat" text if valid. Returns null if not a coordinate pair.
     * Supports both Chinese "lng,lat" (common when copying from Amap picker) and standard "lat,lng".
     */
    public static GeoPoint tryParseSmartPair(String raw) {
        if (raw == null) return null;
        Matcher m = COORD_PAIR.matcher(raw);
        if (!m.matches()) return null;
        try {
            double first = Double.parseDouble(m.group(1));
            double second = Double.parseDouble(m.group(2));
            if (Math.abs(first) <= 90.0 && Math.abs(second) <= 180.0) {
                // If first > 55 and second <= 55 (e.g. "121.4737, 31.2304" Amap order), swap to lat, lon
                if (Math.abs(first) > 65.0 && Math.abs(second) <= 65.0) {
                    return new GeoPoint(second, first);
                }
                return new GeoPoint(first, second);
            }
            if (Math.abs(second) <= 90.0 && Math.abs(first) <= 180.0) {
                return new GeoPoint(second, first);
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    public String formatShort() {
        return String.format(Locale.US, "%.5f, %.5f", latitude, longitude);
    }

    public String formatExact() {
        return String.format(Locale.US, "%.6f, %.6f", latitude, longitude);
    }

    public String formatGcj02Exact() {
        double[] gcj = toGcj02();
        return String.format(Locale.US, "%.6f, %.6f", gcj[0], gcj[1]);
    }

    public double[] toGcj02() {
        return wgs84ToGcj02(latitude, longitude);
    }

    public static GeoPoint fromGcj02(double gcjLat, double gcjLon) {
        double[] wgs = gcj02ToWgs84(gcjLat, gcjLon);
        return new GeoPoint(
                Math.max(-90.0, Math.min(90.0, wgs[0])),
                Math.max(-180.0, Math.min(180.0, wgs[1])));
    }

    public static boolean usesGcj02Offset(double lat, double lon) {
        if (lon < 73.66 || lon > 135.05 || lat < 3.86 || lat > 53.55) {
            return false;
        }
        // Taiwan Island uses WGS-84 without GCJ-02 shift
        if (lat >= 21.80 && lat <= 25.40 && lon >= 119.90 && lon <= 122.20) {
            return false;
        }
        return true;
    }

    public static double[] wgs84ToGcj02(double wgsLat, double wgsLon) {
        if (!usesGcj02Offset(wgsLat, wgsLon)) {
            return new double[]{wgsLat, wgsLon};
        }
        double dLat = transformLat(wgsLon - 105.0, wgsLat - 35.0);
        double dLon = transformLon(wgsLon - 105.0, wgsLat - 35.0);
        double radLat = wgsLat / 180.0 * Math.PI;
        double magic = Math.sin(radLat);
        magic = 1 - KRASOVSKY_EE * magic * magic;
        double sqrtMagic = Math.sqrt(magic);
        dLat = (dLat * 180.0) / ((KRASOVSKY_A * (1 - KRASOVSKY_EE)) / (magic * sqrtMagic) * Math.PI);
        dLon = (dLon * 180.0) / (KRASOVSKY_A / sqrtMagic * Math.cos(radLat) * Math.PI);
        return new double[]{wgsLat + dLat, wgsLon + dLon};
    }

    public static double[] gcj02ToWgs84(double gcjLat, double gcjLon) {
        if (!usesGcj02Offset(gcjLat, gcjLon)) {
            return new double[]{gcjLat, gcjLon};
        }
        double wgsLat = gcjLat;
        double wgsLon = gcjLon;
        for (int i = 0; i < 6; i++) {
            double[] est = wgs84ToGcj02(wgsLat, wgsLon);
            double dLat = est[0] - gcjLat;
            double dLon = est[1] - gcjLon;
            wgsLat -= dLat;
            wgsLon -= dLon;
            if (Math.abs(dLat) < 1e-9 && Math.abs(dLon) < 1e-9) {
                break;
            }
        }
        return new double[]{wgsLat, wgsLon};
    }

    private static double transformLat(double x, double y) {
        double ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(y * Math.PI) + 40.0 * Math.sin(y / 3.0 * Math.PI)) * 2.0 / 3.0;
        ret += (160.0 * Math.sin(y / 12.0 * Math.PI) + 320.0 * Math.sin(y * Math.PI / 30.0)) * 2.0 / 3.0;
        return ret;
    }

    private static double transformLon(double x, double y) {
        double ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(x * Math.PI) + 40.0 * Math.sin(x / 3.0 * Math.PI)) * 2.0 / 3.0;
        ret += (150.0 * Math.sin(x / 12.0 * Math.PI) + 300.0 * Math.sin(x / 30.0 * Math.PI)) * 2.0 / 3.0;
        return ret;
    }

    public static double lonToWorldX(double longitude, double worldSize) {
        return (longitude + 180.0) / 360.0 * worldSize;
    }

    public static double latToWorldY(double latitude, double worldSize) {
        double clamped = Math.max(-MAX_MERCATOR_LAT, Math.min(MAX_MERCATOR_LAT, latitude));
        double sin = Math.sin(Math.toRadians(clamped));
        return (0.5 - Math.log((1.0 + sin) / (1.0 - sin)) / (4.0 * Math.PI)) * worldSize;
    }

    public static double[] worldToLatLon(double x, double y, double worldSize) {
        double wrappedX = ((x % worldSize) + worldSize) % worldSize;
        double clampedY = Math.max(0.0, Math.min(worldSize, y));
        double lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1.0 - 2.0 * clampedY / worldSize))));
        double lon = wrappedX / worldSize * 360.0 - 180.0;
        return new double[]{lat, lon};
    }
}
