package io.virtualapp.home;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.CRC32;

/** A bounded private ancillary PNG chunk: pixels and editable style have one atomic commit. */
final class IconPngMetadata {
    private static final byte[] SIGNATURE = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
    // PNG: ancillary, private, reserved-bit valid, safe to copy. Standard decoders ignore this chunk.
    private static final byte[] STYLE_TYPE = {'k', 'i', 'S', 't'};

    private IconPngMetadata() { }

    /** Only called with a freshly compressed bitmap, never with an arbitrary imported PNG. */
    static byte[] attach(byte[] png, IconStyle style) throws IOException {
        Parsed parsed = parse(png);
        if (parsed.style != null) throw new IOException("图标包含重复的样式数据");
        byte[] metadata = style.encode();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(png.length + metadata.length + 12);
        bytes.write(png, 0, parsed.endOffset);
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeInt(metadata.length);
            output.write(STYLE_TYPE);
            output.write(metadata);
            CRC32 crc = new CRC32();
            crc.update(STYLE_TYPE);
            crc.update(metadata);
            output.writeInt((int) crc.getValue());
            output.write(png, parsed.endOffset, png.length - parsed.endOffset);
        }
        return bytes.toByteArray();
    }

    /** A legacy/picture PNG returns null; corrupt or unsupported style data throws without writing. */
    static IconStyle read(byte[] png) throws IOException {
        return parse(png).style;
    }

    private static Parsed parse(byte[] png) throws IOException {
        if (png.length < SIGNATURE.length) throw new IOException("图标不是有效的 PNG");
        for (int i = 0; i < SIGNATURE.length; i++) {
            if (png[i] != SIGNATURE[i]) throw new IOException("图标不是有效的 PNG");
        }
        boolean header = false;
        boolean imageData = false;
        IconStyle style = null;
        int offset = SIGNATURE.length;
        while (offset <= png.length - 12) {
            int length = integer(png, offset);
            if (length < 0 || length > png.length - offset - 12) {
                throw new IOException("PNG 数据块大小无效");
            }
            CRC32 crc = new CRC32();
            crc.update(png, offset + 4, length + 4);
            if ((int) crc.getValue() != integer(png, offset + 8 + length)) {
                throw new IOException("PNG 数据校验失败");
            }
            if (type(png, offset, 'I', 'H', 'D', 'R')) {
                if (header || offset != SIGNATURE.length || length != 13
                        || integer(png, offset + 8) != AppIcons.SIZE
                        || integer(png, offset + 12) != AppIcons.SIZE) {
                    throw new IOException("图标 PNG 尺寸或文件头无效");
                }
                header = true;
            } else if (!header) {
                throw new IOException("PNG 缺少文件头");
            } else if (type(png, offset, 'k', 'i', 'S', 't')) {
                if (style != null || length == 0 || length > IconStyle.MAX_METADATA_BYTES) {
                    throw new IOException("图标样式数据大小无效或重复");
                }
                style = IconStyle.decode(Arrays.copyOfRange(png, offset + 8, offset + 8 + length));
            } else if (type(png, offset, 'I', 'D', 'A', 'T')) {
                imageData = true;
            } else if (type(png, offset, 'I', 'E', 'N', 'D')) {
                if (length != 0 || !imageData || offset + 12 != png.length) {
                    throw new IOException("PNG 结尾无效");
                }
                return new Parsed(offset, style);
            }
            offset += length + 12;
        }
        throw new IOException("PNG 数据不完整");
    }

    private static boolean type(byte[] png, int offset, int a, int b, int c, int d) {
        return png[offset + 4] == a && png[offset + 5] == b
                && png[offset + 6] == c && png[offset + 7] == d;
    }

    private static int integer(byte[] bytes, int offset) {
        return (bytes[offset] & 255) << 24 | (bytes[offset + 1] & 255) << 16
                | (bytes[offset + 2] & 255) << 8 | bytes[offset + 3] & 255;
    }

    private static final class Parsed {
        final int endOffset;
        final IconStyle style;

        Parsed(int endOffset, IconStyle style) {
            this.endOffset = endOffset;
            this.style = style;
        }
    }
}
