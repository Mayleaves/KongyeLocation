package io.virtualapp.home;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Locale;

/** Immutable, explicitly chosen icon appearance. It never derives text from a clone's userId. */
public final class IconStyle {
    public static final int MAX_TEXT_CODE_POINTS = 8;
    static final int MAX_METADATA_BYTES = 256;
    private static final int FORMAT_VERSION = 1;

    public enum Mode {
        PATTERN("图案"), SOLID("纯色"), TEXT("文字");

        public final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    public enum Pattern {
        STAR("星星"), HEART("爱心"), PIN("定位"), SHIELD("盾牌"),
        SUN("太阳"), MOON("月亮"), LEAF("叶子"), CLOUD("云朵");

        public final String label;

        Pattern(String label) {
            this.label = label;
        }
    }

    public final Mode mode;
    public final Pattern pattern;
    public final int backgroundColor;
    public final int foregroundColor;
    public final String text;

    /** Empty text is allowed for a live draft; PATTERN/TEXT may explicitly choose a transparent background. */
    public IconStyle(Mode mode, Pattern pattern, int backgroundColor, int foregroundColor, String text) {
        if (mode == null || pattern == null) throw new IllegalArgumentException("请选择图标样式");
        int backgroundAlpha = backgroundColor >>> 24;
        if ((foregroundColor >>> 24) != 255 || (backgroundAlpha != 255 && backgroundAlpha != 0)) {
            throw new IllegalArgumentException("前景必须是纯色，背景请选择纯色或透明");
        }
        if (mode == Mode.SOLID && backgroundAlpha != 255) {
            throw new IllegalArgumentException("纯色图标需要实际的背景颜色");
        }
        this.mode = mode;
        this.pattern = pattern;
        this.backgroundColor = backgroundAlpha == 0 ? 0 : backgroundColor;
        this.foregroundColor = foregroundColor;
        this.text = normalizeText(text);
    }

    /** An unsaved starting point only; opening the editor never applies this style. */
    public static IconStyle defaultStyle() {
        return new IconStyle(Mode.PATTERN, Pattern.STAR, 0xFFDF6E5B, 0xFFFFFFFF, "");
    }

    public void validateForSave() {
        if (mode == Mode.TEXT && text.isEmpty()) throw new IllegalArgumentException("请输入图标文字");
    }

    public static String normalizeText(String raw) {
        String value = raw == null ? "" : raw;
        if (value.codePointCount(0, value.length()) > MAX_TEXT_CODE_POINTS) {
            throw new IllegalArgumentException("图标文字最多 " + MAX_TEXT_CODE_POINTS + " 个 Unicode 字符");
        }
        for (int i = 0; i < value.length();) {
            int cp = value.codePointAt(i);
            int type = Character.getType(cp);
            if (Character.isISOControl(cp) || type == Character.SURROGATE
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR) {
                throw new IllegalArgumentException("图标文字不能包含换行、控制字符或不完整的字符");
            }
            i += Character.charCount(cp);
        }
        int start = 0;
        int end = value.length();
        while (start < end && isSpace(value.codePointAt(start))) {
            start += Character.charCount(value.codePointAt(start));
        }
        while (end > start && isSpace(value.codePointBefore(end))) {
            end -= Character.charCount(value.codePointBefore(end));
        }
        return value.substring(start, end);
    }

    private static boolean isSpace(int cp) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
    }

    /** Accepts RRGGBB or #RRGGBB, never named colors or an implicit alpha channel. */
    public static int parseHex(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.startsWith("#")) value = value.substring(1);
        if (value.length() != 6) throw new IllegalArgumentException("请输入 6 位 HEX 颜色，例如 #DF6E5B");
        int rgb = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            int digit = c >= '0' && c <= '9' ? c - '0'
                    : c >= 'A' && c <= 'F' ? c - 'A' + 10
                    : c >= 'a' && c <= 'f' ? c - 'a' + 10 : -1;
            if (digit < 0) throw new IllegalArgumentException("HEX 颜色只能使用 0–9 和 A–F");
            rgb = (rgb << 4) | digit;
        }
        return 0xFF000000 | rgb;
    }

    public static String toHex(int color) {
        return String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF);
    }

    byte[] encode() throws IOException {
        validateForSave();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeByte(FORMAT_VERSION);
            // Stable names, not enum ordinals; adding a pattern must not reinterpret old icons.
            output.writeUTF(mode.name());
            output.writeUTF(pattern.name());
            output.writeInt(backgroundColor);
            output.writeInt(foregroundColor);
            output.writeUTF(text);
        }
        if (bytes.size() > MAX_METADATA_BYTES) throw new IOException("图标样式数据过大");
        return bytes.toByteArray();
    }

    static IconStyle decode(byte[] encoded) throws IOException {
        if (encoded.length == 0 || encoded.length > MAX_METADATA_BYTES) {
            throw new IOException("图标样式数据大小无效");
        }
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(encoded))) {
            if (input.readUnsignedByte() != FORMAT_VERSION) throw new IOException("不支持此图标样式版本");
            Mode mode = Mode.valueOf(input.readUTF());
            Pattern pattern = Pattern.valueOf(input.readUTF());
            int background = input.readInt();
            int foreground = input.readInt();
            String text = input.readUTF();
            if (input.read() != -1) throw new IOException("图标样式包含多余数据");
            IconStyle style = new IconStyle(mode, pattern, background, foreground, text);
            style.validateForSave();
            return style;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("图标样式数据无效", invalid);
        }
    }
}
