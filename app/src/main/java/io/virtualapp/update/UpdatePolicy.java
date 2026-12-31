package io.virtualapp.update;

/** Pure update decisions shared by networking, UI and standalone regression checks. */
public final class UpdatePolicy {
    public static final long SILENT_INTERVAL_MS = 6L * 60L * 60L * 1000L;
    public static final long FAILURE_RETRY_MS = 15L * 60L * 1000L;
    public enum Status { AVAILABLE, CURRENT, AHEAD, FAILED }

    private UpdatePolicy() { }

    public static String normalizeVersion(String raw) {
        if (raw == null) return "0.0.0";
        String value = raw.trim();
        if (value.startsWith("v") || value.startsWith("V")) value = value.substring(1).trim();
        int dash = value.indexOf('-');
        if (dash > 0) value = value.substring(0, dash);
        return value.isEmpty() ? "0.0.0" : value;
    }

    public static int compareVersions(String left, String right) {
        String[] first = normalizeVersion(left).split("\\.");
        String[] second = normalizeVersion(right).split("\\.");
        for (int i = 0; i < Math.max(first.length, second.length); i++) {
            int a = i < first.length ? component(first[i]) : 0;
            int b = i < second.length ? component(second[i]) : 0;
            if (a != b) return Integer.compare(a, b);
        }
        return 0;
    }

    private static int component(String value) {
        int end = 0;
        while (end < value.length() && value.charAt(end) >= '0' && value.charAt(end) <= '9') end++;
        if (end == 0) return 0;
        try { return Integer.parseInt(value.substring(0, end)); }
        catch (NumberFormatException tooLarge) { return 0; }
    }

    public static boolean isReleaseTag(String tag) {
        return tag != null && tag.trim().matches("[vV]?[0-9]+(?:\\.[0-9]+){1,3}");
    }

    public static Status status(String installed, String latest) {
        if (latest == null) return Status.FAILED;
        int compared = compareVersions(latest, installed);
        return compared > 0 ? Status.AVAILABLE : compared == 0 ? Status.CURRENT : Status.AHEAD;
    }

    public static boolean silentCheckDue(long now, long lastSuccess, long lastAttempt, boolean hasCached) {
        if (hasCached && recent(now, lastSuccess, SILENT_INTERVAL_MS)) return false;
        return !recent(now, lastAttempt, FAILURE_RETRY_MS);
    }

    private static boolean recent(long now, long timestamp, long interval) {
        return timestamp > 0 && now >= timestamp && now - timestamp < interval;
    }

    /** First installation is recorded silently; a later application upgrade has a one-time notice. */
    public static boolean announcementDue(String installed, String previouslyShown) {
        return previouslyShown != null && !previouslyShown.isEmpty() && !installed.equals(previouslyShown);
    }
}
