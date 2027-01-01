package io.virtualapp.clicker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strict AOSP-style window metadata, not view/content inspection. Unknown formats fail closed.
 * Window #0 is the top of the unfiltered window dump. Both focused displays must be 0.
 */
public final class ClickerShellWindowSnapshot {
    static final int MAX_DUMP_CHARS = 256 * 1024;
    private static final int MAX_COMPONENT_CHARS = 512;
    private static final int MAX_BLOCKERS = 64;
    private static final int MAX_ENCODED_CHARS = 8192;
    private static final Pattern PACKAGE = Pattern.compile(
            "[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final Pattern CLASS = Pattern.compile(
            "[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)+");
    private static final Pattern TOKEN = Pattern.compile("[0-9a-fA-F]{1,16}");
    private static final Pattern INTEGER = Pattern.compile("-?(?:0|[1-9][0-9]*)");
    private static final Pattern OWN_PREFIX = Pattern.compile(
            "连点器:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}:");
    private static final Pattern OWN_KIND = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final Pattern FOCUS = Pattern.compile(
            "mCurrentFocus\\s*=\\s*Window\\{([0-9a-fA-F]{1,16}) u([0-9]+) (\\S+)\\}");
    private static final Pattern TOP_DISPLAY = Pattern.compile(
            "mTopFocusedDisplayId\\s*=\\s*(-?[0-9]+)");
    private static final Pattern WINDOW = Pattern.compile(
            "Window #([0-9]+) Window\\{([0-9a-fA-F]{1,16}) u([0-9]+) ([^{}\\r\\n]+)\\}:");
    private static final Pattern NUMBER_FIELD = Pattern.compile(
            "(?:^|\\s)(mDisplayId|mOwnerUid)\\s*=\\s*");
    private static final Pattern NUMBER_VALUE = Pattern.compile("(-?[0-9]+)(?=\\s|$)");
    private static final Pattern BOOLEAN_FIELD = Pattern.compile(
            "(?:^|\\s)(mHasSurface|isOnScreen|isVisible)\\s*=\\s*");
    private static final Pattern BOOLEAN_VALUE = Pattern.compile("(true|false)(?=\\s|$)");
    private static final Pattern TYPE_FIELD = Pattern.compile("(?:^|\\s)ty\\s*=\\s*");
    private static final Pattern TYPE_VALUE = Pattern.compile("([A-Z_]+|[0-9]+)(?=\\s|\\}|$)");
    private static final Pattern LEGACY_FRAME = Pattern.compile("(?:^|\\s)mFrame\\s*=\\s*");
    private static final Pattern FRAMES_FRAME = Pattern.compile("(?:^|\\s)frame\\s*=\\s*");
    private static final Pattern RECTANGLE = Pattern.compile(
            "\\[\\s*(-?[0-9]+)\\s*,\\s*(-?[0-9]+)\\s*\\]\\s*"
                    + "\\[\\s*(-?[0-9]+)\\s*,\\s*(-?[0-9]+)\\s*\\](?=\\s|$)");
    private static final ClickerShellWindowSnapshot INVALID = new ClickerShellWindowSnapshot(
            "", "", new Bounds(0, 0, 0, 0), Collections.emptyList());

    /** Canonical package/fully.qualified.Class, preserving class and token case. */
    public final String component;
    public final String token;
    public final int left;
    public final int top;
    public final int right;
    public final int bottom;
    /** Visible higher-z windows, clipped to the focused frame; immutable metadata only. */
    public final List<Bounds> blockers;

    public static final class Bounds {
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;

        private Bounds(int left, int top, int right, int bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        private boolean nonempty() { return left < right && top < bottom; }
        private boolean contains(int x, int y) {
            return x >= left && x < right && y >= top && y < bottom;
        }
        private String encode() { return left + "," + top + "," + right + "," + bottom; }
        private boolean same(Bounds other) {
            return left == other.left && top == other.top && right == other.right && bottom == other.bottom;
        }
    }

    private ClickerShellWindowSnapshot(String component, String token, Bounds frame, List<Bounds> blockers) {
        this.component = component;
        this.token = token;
        left = frame.left;
        top = frame.top;
        right = frame.right;
        bottom = frame.bottom;
        this.blockers = Collections.unmodifiableList(new ArrayList<>(blockers));
    }

    public boolean valid() {
        return !component.isEmpty() && !token.isEmpty() && left < right && top < bottom;
    }

    /** Physical frame only. Right/bottom are exclusive; additionally check obstructed(x,y). */
    public boolean contains(int x, int y) {
        return valid() && x >= left && x < right && y >= top && y < bottom;
    }

    public boolean obstructed(int x, int y) {
        if (!valid()) return true;
        for (Bounds blocker : blockers) if (blocker.contains(x, y)) return true;
        return false;
    }

    static ClickerShellWindowSnapshot invalid() { return INVALID; }

    static boolean validOwnWindowPrefix(String prefix) {
        return prefix == null || prefix.isEmpty() || (prefix.length() <= 64 && OWN_PREFIX.matcher(prefix).matches());
    }

    /** Without an owner nonce, no host/third-party overlay is exempted. */
    public static ClickerShellWindowSnapshot parse(String text) {
        return parse(text, null, -1);
    }

    public static ClickerShellWindowSnapshot parse(String text, String ownWindowPrefix, int hostUid) {
        if (text == null || text.length() > MAX_DUMP_CHARS || text.indexOf('\0') >= 0
                || !validOwnWindowPrefix(ownWindowPrefix)) return INVALID;
        boolean hasPrefix = ownWindowPrefix != null && !ownWindowPrefix.isEmpty();
        if (hasPrefix && hostUid < 10000) return INVALID;
        try {
            return parseChecked(text.split("\\r?\\n", -1), hasPrefix ? ownWindowPrefix : null, hostUid);
        } catch (IllegalArgumentException malformed) {
            return INVALID;
        }
    }

    private static ClickerShellWindowSnapshot parseChecked(String[] lines, String ownPrefix, int hostUid) {
        String component = null;
        String token = null;
        int user = -1;
        boolean topDisplaySeen = false;
        for (String original : lines) {
            String line = original.trim();
            if (field(line, "mTopFocusedDisplayId")) {
                Matcher display = TOP_DISPLAY.matcher(line);
                if (!display.matches() || Integer.parseInt(display.group(1)) != 0) return INVALID;
                topDisplaySeen = true;
            }
            if (field(line, "mCurrentFocus")) {
                Matcher focus = FOCUS.matcher(line);
                if (!focus.matches()) return INVALID; // Includes null and non-component system titles.
                String nextComponent = normalizeComponent(focus.group(3));
                int nextUser = Integer.parseInt(focus.group(2));
                if (nextComponent == null || nextUser < 0) return INVALID;
                if (token != null && (!token.equals(focus.group(1))
                        || !component.equals(nextComponent) || user != nextUser)) return INVALID;
                component = nextComponent;
                token = focus.group(1);
                user = nextUser;
            }
        }
        if (!topDisplaySeen || token == null) return INVALID;

        List<Window> above = new ArrayList<>();
        Window current = null;
        Window focused = null;
        int expectedIndex = 0;
        for (String original : lines) {
            String line = original.trim();
            int indent = indentation(original);
            if (line.startsWith("Window #")) {
                Matcher header = WINDOW.matcher(line);
                if (!header.matches() || Integer.parseInt(header.group(1)) != expectedIndex++) return INVALID;
                current = new Window(header.group(2), Integer.parseInt(header.group(3)), header.group(4), indent);
                if (token.equals(current.token)) {
                    if (focused != null || current.user != user
                            || !component.equals(normalizeComponent(current.title))) return INVALID;
                    focused = current;
                } else if (focused == null) {
                    above.add(current);
                } else {
                    current = null; // Metadata below the focused window cannot cover it.
                }
                continue;
            }
            if (current != null && !line.isEmpty() && indent <= current.indent) current = null;
            if (current != null) current.read(line);
        }
        if (focused == null || focused.display == null || focused.display != 0
                || !focused.visible() || !Boolean.TRUE.equals(focused.onScreen)
                || !Boolean.TRUE.equals(focused.visible) || focused.owner == null || focused.owner < 10000
                || focused.user != focused.owner / 100000 || focused.type == null
                || (focused.type != 1 && focused.type != 2) || focused.frame == null
                || !focused.frame.nonempty()) return INVALID;

        List<Bounds> blockers = new ArrayList<>();
        for (Window window : above) {
            if (window.display == null || window.display < 0) return INVALID;
            if (window.display != 0) continue;
            if (!window.visible()) continue;
            if (window.owner == null || window.owner < 0 || window.type == null || window.frame == null
                    || !window.frame.nonempty() || window.user != window.owner / 100000) return INVALID;
            if (ownPrefix != null && window.owner == hostUid && (window.type == 2038 || window.type == 2032)
                    && window.title.startsWith(ownPrefix)
                    && OWN_KIND.matcher(window.title.substring(ownPrefix.length())).matches()) continue;
            Bounds overlap = new Bounds(Math.max(focused.frame.left, window.frame.left),
                    Math.max(focused.frame.top, window.frame.top), Math.min(focused.frame.right, window.frame.right),
                    Math.min(focused.frame.bottom, window.frame.bottom));
            // System bars are NOT exempted by title/type: an expanded full-screen bar must block taps.
            if (overlap.nonempty()) {
                if (blockers.size() >= MAX_BLOCKERS) return INVALID;
                blockers.add(overlap);
            }
        }
        return new ClickerShellWindowSnapshot(component, token, focused.frame, blockers);
    }

    private static final class Window {
        final String token;
        final int user;
        final String title;
        final int indent;
        Integer display;
        Integer owner;
        Integer type;
        Boolean surface;
        Boolean onScreen;
        Boolean visible;
        Bounds frame;
        boolean inAttrs;

        Window(String token, int user, String title, int indent) {
            this.token = token;
            this.user = user;
            this.title = title;
            this.indent = indent;
        }

        void read(String line) {
            Matcher number = NUMBER_FIELD.matcher(line);
            while (number.find()) {
                Matcher value = NUMBER_VALUE.matcher(line).region(number.end(), line.length());
                if (!value.lookingAt()) throw new IllegalArgumentException("Unknown window number");
                int next = Integer.parseInt(value.group(1));
                if ("mDisplayId".equals(number.group(1))) display = consistent(display, next);
                else owner = consistent(owner, next);
            }
            Matcher bool = BOOLEAN_FIELD.matcher(line);
            while (bool.find()) {
                Matcher value = BOOLEAN_VALUE.matcher(line).region(bool.end(), line.length());
                if (!value.lookingAt()) throw new IllegalArgumentException("Unknown visibility");
                boolean next = Boolean.parseBoolean(value.group(1));
                switch (bool.group(1)) {
                    case "mHasSurface": surface = consistent(surface, next); break;
                    case "isOnScreen": onScreen = consistent(onScreen, next); break;
                    default: visible = consistent(visible, next);
                }
            }
            if (field(line, "mAttrs")) {
                if (!line.startsWith("mAttrs={")) throw new IllegalArgumentException("Unknown attributes");
                inAttrs = true;
            }
            if (inAttrs) {
                Matcher marker = TYPE_FIELD.matcher(line);
                while (marker.find()) {
                    Matcher value = TYPE_VALUE.matcher(line).region(marker.end(), line.length());
                    if (!value.lookingAt()) throw new IllegalArgumentException("Unknown window type");
                    type = consistent(type, type(value.group(1)));
                }
                if (line.indexOf('}') >= 0) inAttrs = false;
            }
            frame = readFrames(line, LEGACY_FRAME, frame);
            if (line.startsWith("Frames:")) frame = readFrames(line, FRAMES_FRAME, frame);
        }

        boolean visible() {
            if (surface == null || onScreen == null || visible == null || inAttrs) {
                throw new IllegalArgumentException("Missing visibility metadata");
            }
            if (!surface && (onScreen || visible)) throw new IllegalArgumentException("Conflicting visibility");
            return onScreen || visible; // An animating/on-screen window blocks even if isVisible=false.
        }
    }

    private static int type(String name) {
        if (name.matches("[0-9]+")) {
            int result = Integer.parseInt(name);
            if (result <= 0) throw new IllegalArgumentException("Invalid window type");
            return result;
        }
        switch (name) {
            case "BASE_APPLICATION": return 1;
            case "APPLICATION": return 2;
            case "APPLICATION_PANEL": return 1000;
            case "APPLICATION_ATTACHED_DIALOG": return 1003;
            case "STATUS_BAR": return 2000;
            case "SYSTEM_ALERT": return 2003;
            case "TOAST": return 2005;
            case "SYSTEM_OVERLAY": return 2006;
            case "SYSTEM_DIALOG": return 2008;
            case "INPUT_METHOD": return 2011;
            case "INPUT_METHOD_DIALOG": return 2012;
            case "NAVIGATION_BAR": return 2019;
            case "ACCESSIBILITY_OVERLAY": return 2032;
            case "APPLICATION_OVERLAY": return 2038;
            default: throw new IllegalArgumentException("Unsupported window type label");
        }
    }

    private static <T> T consistent(T previous, T next) {
        if (previous != null && !previous.equals(next)) throw new IllegalArgumentException("Conflicting metadata");
        return next;
    }

    private static Bounds readFrames(String line, Pattern field, Bounds previous) {
        Matcher marker = field.matcher(line);
        while (marker.find()) {
            Matcher rectangle = RECTANGLE.matcher(line).region(marker.end(), line.length());
            if (!rectangle.lookingAt()) throw new IllegalArgumentException("Unknown window frame");
            Bounds next = new Bounds(Integer.parseInt(rectangle.group(1)), Integer.parseInt(rectangle.group(2)),
                    Integer.parseInt(rectangle.group(3)), Integer.parseInt(rectangle.group(4)));
            if (previous != null && !previous.same(next)) throw new IllegalArgumentException("Conflicting frames");
            previous = next;
        }
        return previous;
    }

    /** Version 1: identity, four frame integers, blocker count, then comma-separated blocker frames. */
    public String encode() {
        if (!valid()) return "";
        StringBuilder result = new StringBuilder("1|").append(component).append('|').append(token).append('|')
                .append(left).append('|').append(top).append('|').append(right).append('|').append(bottom)
                .append('|').append(blockers.size());
        for (Bounds blocker : blockers) result.append('|').append(blocker.encode());
        return result.toString();
    }

    public static ClickerShellWindowSnapshot decode(String encoded) {
        if (encoded == null || encoded.length() > MAX_ENCODED_CHARS) return INVALID;
        String[] parts = encoded.split("\\|", -1);
        if (parts.length < 8 || !"1".equals(parts[0])) return INVALID;
        String component = normalizeComponent(parts[1]);
        if (component == null || !component.equals(parts[1]) || !TOKEN.matcher(parts[2]).matches()) return INVALID;
        try {
            int count = integer(parts[7]);
            if (count < 0 || count > MAX_BLOCKERS || parts.length != 8 + count) return INVALID;
            Bounds frame = new Bounds(integer(parts[3]), integer(parts[4]), integer(parts[5]), integer(parts[6]));
            if (!frame.nonempty()) return INVALID;
            List<Bounds> blockers = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                String[] coordinates = parts[8 + i].split(",", -1);
                if (coordinates.length != 4) return INVALID;
                Bounds blocker = new Bounds(integer(coordinates[0]), integer(coordinates[1]),
                        integer(coordinates[2]), integer(coordinates[3]));
                if (!blocker.nonempty() || blocker.left < frame.left || blocker.top < frame.top
                        || blocker.right > frame.right || blocker.bottom > frame.bottom) return INVALID;
                blockers.add(blocker);
            }
            ClickerShellWindowSnapshot result = new ClickerShellWindowSnapshot(component, parts[2], frame, blockers);
            return result.encode().equals(encoded) ? result : INVALID;
        } catch (IllegalArgumentException malformed) {
            return INVALID;
        }
    }

    private static int integer(String text) {
        if (!INTEGER.matcher(text).matches()) throw new IllegalArgumentException("Invalid integer");
        return Integer.parseInt(text);
    }

    private static String normalizeComponent(String value) {
        if (value == null || value.length() > MAX_COMPONENT_CHARS) return null;
        int slash = value.indexOf('/');
        if (slash <= 0 || slash != value.lastIndexOf('/') || slash == value.length() - 1) return null;
        String packageName = value.substring(0, slash);
        String className = value.substring(slash + 1);
        if (!PACKAGE.matcher(packageName).matches()) return null;
        if (className.startsWith(".")) className = packageName + className;
        else if (className.indexOf('.') < 0) className = packageName + "." + className;
        if (!CLASS.matcher(className).matches()) return null;
        String normalized = packageName + "/" + className;
        return normalized.length() <= MAX_COMPONENT_CHARS ? normalized : null;
    }

    private static boolean field(String line, String name) {
        return line.startsWith(name) && (line.length() == name.length()
                || line.charAt(name.length()) == '=' || Character.isWhitespace(line.charAt(name.length())));
    }

    private static int indentation(String line) {
        int index = 0;
        while (index < line.length() && (line.charAt(index) == ' ' || line.charAt(index) == '\t')) index++;
        return index;
    }
}
