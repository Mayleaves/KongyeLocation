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
    private static final Pattern ANIMATOR_WINDOW = Pattern.compile(
            "Window #[0-9]+: WindowStateAnimator\\{[^{}\\r\\n]+\\}");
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
    private static final Pattern GIVEN_CONTENT_INSETS = Pattern.compile("(?:^|\\s)mGivenContentInsets\\s*=\\s*");
    private static final Pattern RECTANGLE = Pattern.compile(
            "\\[\\s*(-?[0-9]+)\\s*,\\s*(-?[0-9]+)\\s*\\]\\s*"
                    + "\\[\\s*(-?[0-9]+)\\s*,\\s*(-?[0-9]+)\\s*\\](?=\\s|$)");
    private static final ClickerShellWindowSnapshot INVALID = new ClickerShellWindowSnapshot(
            "", "", new Bounds(0, 0, 0, 0), Collections.emptyList(), false, -1, -1, -1);

    /** Canonical package/fully.qualified.Class, preserving class and token case. */
    public final String component;
    public final String token;
    public final int ownerUid;
    public final int androidUserId;
    public final int left;
    public final int top;
    public final int right;
    public final int bottom;
    /** Visible higher-z windows, clipped to the focused frame; immutable metadata only. */
    public final List<Bounds> blockers;
    /** Any visible default-display IME pauses input, including a floating keyboard/dialog. */
    public final boolean keyboardVisible;
    /** Proven top of a wide bottom IME; -1 when no useful placement boundary is available. */
    public final int keyboardTop;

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

    private ClickerShellWindowSnapshot(String component, String token, Bounds frame, List<Bounds> blockers,
                                       boolean keyboardVisible, int keyboardTop, int ownerUid, int androidUserId) {
        this.component = component;
        this.token = token;
        this.ownerUid = ownerUid;
        this.androidUserId = androidUserId;
        left = frame.left;
        top = frame.top;
        right = frame.right;
        bottom = frame.bottom;
        this.blockers = Collections.unmodifiableList(new ArrayList<>(blockers));
        this.keyboardVisible = keyboardVisible;
        this.keyboardTop = keyboardTop;
    }

    public boolean valid() {
        return !component.isEmpty() && !token.isEmpty() && ownerUid >= 10000
                && androidUserId == ownerUid / 100000 && left < right && top < bottom;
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
        for (String original : lines) {
            String line = original.trim();
            if (field(line, "mTopFocusedDisplayId")) {
                Matcher display = TOP_DISPLAY.matcher(line);
                if (!display.matches() || Integer.parseInt(display.group(1)) != 0) return INVALID;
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
        // Older Android dumps omit mTopFocusedDisplayId. The matched focused window must
        // still carry mDisplayId=0 below; a present non-default global display was rejected.
        if (token == null) return INVALID;

        List<Window> above = new ArrayList<>();
        Window current = null;
        Window focused = null;
        int expectedIndex = 0;
        for (String original : lines) {
            String line = original.trim();
            int indent = indentation(original);
            if (line.startsWith("Window #")) {
                if (ANIMATOR_WINDOW.matcher(line).matches()) { current = null; continue; }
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
        boolean keyboardVisible = false;
        int keyboardTop = -1;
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
            boolean ime = window.type == 2011 || window.type == 2012;
            if (ime) keyboardVisible = true;
            // System bars and the IME are NOT exempted from input blockers. Given content
            // insets may only help place controls above a keyboard's transparent full frame.
            if (overlap.nonempty()) {
                if (blockers.size() >= MAX_BLOCKERS) return INVALID;
                blockers.add(overlap);
                if (ime && ((long) overlap.right - overlap.left) * 10
                        >= ((long) focused.frame.right - focused.frame.left) * 7) {
                    int candidate = Math.max(overlap.top, window.inputTop());
                    if (candidate >= 0 && candidate < overlap.bottom) {
                        keyboardTop = keyboardTop < 0 ? candidate : Math.min(keyboardTop, candidate);
                    }
                }
            }
        }
        return new ClickerShellWindowSnapshot(component, token, focused.frame, blockers, keyboardVisible, keyboardTop, focused.owner, focused.user);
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
        Bounds contentInsets;
        boolean inAttrs;
        int attrsDepth;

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
                for (int i = 0; i < line.length(); i++) {
                    if (line.charAt(i) == '{') attrsDepth++;
                    else if (line.charAt(i) == '}') attrsDepth--;
                    if (attrsDepth < 0) throw new IllegalArgumentException("Unbalanced window attributes");
                }
                inAttrs = attrsDepth > 0;
            }
            frame = readFrames(line, LEGACY_FRAME, frame);
            if (line.startsWith("Frames:")) frame = readFrames(line, FRAMES_FRAME, frame);
            if (type != null && (type == 2011 || type == 2012)) {
                contentInsets = readFrames(line, GIVEN_CONTENT_INSETS, contentInsets);
            }
        }

        int inputTop() {
            if (contentInsets == null) return frame.top;
            if (contentInsets.left < 0 || contentInsets.top < 0 || contentInsets.right < 0 || contentInsets.bottom < 0
                    || (long) contentInsets.left + contentInsets.right > (long) frame.right - frame.left
                    || (long) contentInsets.top + contentInsets.bottom > (long) frame.bottom - frame.top) {
                throw new IllegalArgumentException("Invalid IME content insets");
            }
            long top = (long) frame.top + contentInsets.top;
            if (top < Integer.MIN_VALUE || top > Integer.MAX_VALUE) throw new IllegalArgumentException("IME inset overflow");
            return (int) top;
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
            // An unknown non-target window can still be treated as a blocker from its
            // proved visibility/frame. It can never qualify for the own-overlay exemption.
            default: return -1;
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

    /** Version 3 also carries the focused window's real owner UID and Android user. */
    public String encode() {
        if (!valid()) return "";
        StringBuilder result = new StringBuilder("3|").append(component).append('|').append(token).append('|')
                .append(left).append('|').append(top).append('|').append(right).append('|').append(bottom)
                .append('|').append(ownerUid).append('|').append(androidUserId)
                .append('|').append(keyboardVisible ? 1 : 0).append('|').append(keyboardTop)
                .append('|').append(blockers.size());
        for (Bounds blocker : blockers) result.append('|').append(blocker.encode());
        return result.toString();
    }

    public static ClickerShellWindowSnapshot decode(String encoded) {
        if (encoded == null || encoded.length() > MAX_ENCODED_CHARS) return INVALID;
        String[] parts = encoded.split("\\|", -1);
        if (parts.length < 12 || !"3".equals(parts[0])) return INVALID;
        String component = normalizeComponent(parts[1]);
        if (component == null || !component.equals(parts[1]) || !TOKEN.matcher(parts[2]).matches()) return INVALID;
        try {
            int ownerUid = integer(parts[7]), androidUserId = integer(parts[8]);
            if (ownerUid < 10000 || androidUserId < 0 || androidUserId != ownerUid / 100000) return INVALID;
            if (!"0".equals(parts[9]) && !"1".equals(parts[9])) return INVALID;
            boolean keyboardVisible = "1".equals(parts[9]);
            int keyboardTop = integer(parts[10]);
            int count = integer(parts[11]);
            if (count < 0 || count > MAX_BLOCKERS || parts.length != 12 + count) return INVALID;
            Bounds frame = new Bounds(integer(parts[3]), integer(parts[4]), integer(parts[5]), integer(parts[6]));
            if (!frame.nonempty() || keyboardTop < -1 || (!keyboardVisible && keyboardTop != -1)
                    || (keyboardTop >= 0 && (keyboardTop < frame.top || keyboardTop >= frame.bottom))) return INVALID;
            List<Bounds> blockers = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                String[] coordinates = parts[12 + i].split(",", -1);
                if (coordinates.length != 4) return INVALID;
                Bounds blocker = new Bounds(integer(coordinates[0]), integer(coordinates[1]),
                        integer(coordinates[2]), integer(coordinates[3]));
                if (!blocker.nonempty() || blocker.left < frame.left || blocker.top < frame.top
                        || blocker.right > frame.right || blocker.bottom > frame.bottom) return INVALID;
                blockers.add(blocker);
            }
            ClickerShellWindowSnapshot result = new ClickerShellWindowSnapshot(component, parts[2], frame, blockers, keyboardVisible, keyboardTop, ownerUid, androidUserId);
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
