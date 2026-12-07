package dev.rothy.cloner.axml;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The string pool of a binary XML (AXML) document.
 *
 * <p>Strings are decoded when read and re-encoded when written, so new
 * strings can be appended freely. Style data (rare in manifests) is kept as
 * raw bytes, which stays valid because existing indexes never move.
 */
public final class StringPool {
    static final int TYPE = 0x0001;
    private static final int HEADER_SIZE = 28;
    private static final int FLAG_SORTED = 0x1;
    private static final int FLAG_UTF8 = 0x100;

    private final List<String> strings = new ArrayList<>();
    private int flags;
    private int[] styleOffsets = new int[0];
    private byte[] styleData = new byte[0];

    /** Creates an empty UTF-8 pool. */
    public StringPool() {
        this.flags = FLAG_UTF8;
    }

    /**
     * Parses a pool chunk.
     *
     * @param buf buffer positioned anywhere; {@code start} is used
     * @param start offset of the chunk header
     * @return the parsed pool
     */
    static StringPool parse(ByteBuffer buf, int start) {
        StringPool pool = new StringPool();
        int headerSize = Short.toUnsignedInt(buf.getShort(start + 2));
        int size = buf.getInt(start + 4);
        int stringCount = buf.getInt(start + 8);
        int styleCount = buf.getInt(start + 12);
        pool.flags = buf.getInt(start + 16);
        int stringsStart = buf.getInt(start + 20);
        int stylesStart = buf.getInt(start + 24);
        boolean utf8 = (pool.flags & FLAG_UTF8) != 0;

        int offsetsAt = start + headerSize;
        for (int i = 0; i < stringCount; i++) {
            int off = buf.getInt(offsetsAt + i * 4);
            int at = start + stringsStart + off;
            pool.strings.add(utf8 ? readUtf8(buf, at) : readUtf16(buf, at));
        }
        pool.styleOffsets = new int[styleCount];
        for (int i = 0; i < styleCount; i++) {
            pool.styleOffsets[i] = buf.getInt(offsetsAt + (stringCount + i) * 4);
        }
        if (styleCount > 0 && stylesStart > 0) {
            int len = size - stylesStart;
            pool.styleData = new byte[len];
            readBytes(buf, start + stylesStart, pool.styleData);
        }
        return pool;
    }

    /** Number of strings. */
    public int size() {
        return strings.size();
    }

    /** Returns the string at {@code index}, or {@code null} if out of range. */
    public String get(int index) {
        return index >= 0 && index < strings.size() ? strings.get(index) : null;
    }

    /**
     * Appends a string (or reuses an existing identical one past
     * {@code minIndex}) and returns its index.
     *
     * @param value the string
     * @param minIndex lowest index that may be reused; indexes below it are
     *     reserved (they are attribute names bound to the resource map)
     * @return the string's index
     */
    public int intern(String value, int minIndex) {
        for (int i = Math.max(0, minIndex); i < strings.size(); i++) {
            if (strings.get(i).equals(value)) {
                return i;
            }
        }
        strings.add(value);
        // Appended strings break any sort order.
        flags &= ~FLAG_SORTED;
        return strings.size() - 1;
    }

    /** Replaces the string at {@code index}. */
    void set(int index, String value) {
        strings.set(index, value);
        flags &= ~FLAG_SORTED;
    }

    /** Inserts a string at {@code index}, shifting later strings up. */
    void insertAt(int index, String value) {
        strings.add(index, value);
        flags &= ~FLAG_SORTED;
    }

    /** Copies bytes at an absolute offset (works on Java 8 / Android). */
    static void readBytes(ByteBuffer buf, int at, byte[] dst) {
        ByteBuffer d = buf.duplicate();
        d.position(at);
        d.get(dst);
    }

    /** Appends a string unconditionally and returns its index. */
    public int add(String value) {
        strings.add(value);
        flags &= ~FLAG_SORTED;
        return strings.size() - 1;
    }

    /** Serializes the pool chunk. */
    byte[] toBytes() {
        boolean utf8 = (flags & FLAG_UTF8) != 0;
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int[] offsets = new int[strings.size()];
        for (int i = 0; i < strings.size(); i++) {
            offsets[i] = data.size();
            byte[] enc = utf8 ? encodeUtf8(strings.get(i))
                    : encodeUtf16(strings.get(i));
            data.write(enc, 0, enc.length);
        }
        while (data.size() % 4 != 0) {
            data.write(0);
        }
        int count = strings.size();
        int styleCount = styleOffsets.length;
        int stringsStart = HEADER_SIZE + (count + styleCount) * 4;
        int stylesStart = styleCount > 0 ? stringsStart + data.size() : 0;
        int total = stringsStart + data.size() + styleData.length;

        ByteBuffer out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) TYPE);
        out.putShort((short) HEADER_SIZE);
        out.putInt(total);
        out.putInt(count);
        out.putInt(styleCount);
        out.putInt(flags);
        out.putInt(stringsStart);
        out.putInt(stylesStart);
        for (int off : offsets) {
            out.putInt(off);
        }
        for (int off : styleOffsets) {
            out.putInt(off);
        }
        out.put(data.toByteArray());
        out.put(styleData);
        return out.array();
    }

    // ---- encoding -------------------------------------------------------------

    private static String readUtf8(ByteBuffer buf, int at) {
        int[] pos = {at};
        readLen8(buf, pos); // char count, unused
        int byteLen = readLen8(buf, pos);
        byte[] bytes = new byte[byteLen];
        readBytes(buf, pos[0], bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static int readLen8(ByteBuffer buf, int[] pos) {
        int b = Byte.toUnsignedInt(buf.get(pos[0]++));
        if ((b & 0x80) != 0) {
            b = ((b & 0x7f) << 8) | Byte.toUnsignedInt(buf.get(pos[0]++));
        }
        return b;
    }

    private static String readUtf16(ByteBuffer buf, int at) {
        int pos = at;
        int len = Short.toUnsignedInt(buf.getShort(pos));
        pos += 2;
        if ((len & 0x8000) != 0) {
            len = ((len & 0x7fff) << 16) | Short.toUnsignedInt(buf.getShort(pos));
            pos += 2;
        }
        char[] chars = new char[len];
        for (int i = 0; i < len; i++) {
            chars[i] = (char) buf.getShort(pos + i * 2);
        }
        return new String(chars);
    }

    private static byte[] encodeUtf8(String s) {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeLen8(out, s.length());
        writeLen8(out, bytes.length);
        out.write(bytes, 0, bytes.length);
        out.write(0);
        return out.toByteArray();
    }

    private static void writeLen8(ByteArrayOutputStream out, int len) {
        if (len > 0x7f) {
            out.write(((len >> 8) & 0x7f) | 0x80);
        }
        out.write(len & 0xff);
    }

    private static byte[] encodeUtf16(String s) {
        int len = s.length();
        boolean big = len > 0x7fff;
        ByteBuffer out = ByteBuffer.allocate((big ? 4 : 2) + len * 2 + 2)
                .order(ByteOrder.LITTLE_ENDIAN);
        if (big) {
            out.putShort((short) (((len >> 16) & 0x7fff) | 0x8000));
        }
        out.putShort((short) len);
        for (int i = 0; i < len; i++) {
            out.putChar(s.charAt(i));
        }
        out.putShort((short) 0);
        return out.array();
    }

    @Override
    public String toString() {
        return "StringPool" + Arrays.toString(strings.toArray());
    }
}
