package dev.rothy.cloner.axml;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.UnaryOperator;

/**
 * Just enough of {@code resources.arsc} to rewrite string resources.
 *
 * <p>Some apps name a content provider through a string resource
 * ({@code android:authorities="@string/provider_authority"}) and read the
 * same resource in code. Renaming the string in the table's global pool fixes
 * both. Every chunk except the global pool is copied unchanged.
 */
public final class ResourceTable {
    private static final int TYPE_TABLE = 0x0002;
    private static final int TYPE_PACKAGE = 0x0200;
    private static final int TYPE_TYPE = 0x0201;
    private static final int VALUE_STRING = 0x03;
    private static final int FLAG_COMPLEX = 0x0001;
    private static final int FLAG_COMPACT = 0x0008;
    private static final int TYPE_FLAG_SPARSE = 0x01;
    private static final int TYPE_FLAG_OFFSET16 = 0x02;
    private static final int NO_ENTRY = 0xffffffff;

    private final ByteBuffer buf;
    private final int headerSize;
    private final int poolEnd;
    private final StringPool pool;

    private ResourceTable(byte[] bytes) {
        buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (Short.toUnsignedInt(buf.getShort(0)) != TYPE_TABLE) {
            throw new IllegalArgumentException("Not a resource table");
        }
        headerSize = Short.toUnsignedInt(buf.getShort(2));
        if (Short.toUnsignedInt(buf.getShort(headerSize)) != StringPool.TYPE) {
            throw new IllegalArgumentException("Resource table has no string pool");
        }
        pool = StringPool.parse(buf, headerSize);
        poolEnd = headerSize + buf.getInt(headerSize + 4);
    }

    /** Parses a compiled resource table. */
    public static ResourceTable parse(byte[] bytes) {
        return new ResourceTable(bytes);
    }

    /**
     * Global-pool indexes of the plain string values of the given resources,
     * in every configuration.
     */
    public Set<Integer> stringIndexes(Set<Integer> resIds) {
        Set<Integer> found = new TreeSet<>();
        int end = buf.getInt(4);
        for (int pkg = poolEnd; pkg + 8 <= end; pkg += buf.getInt(pkg + 4)) {
            if (buf.getInt(pkg + 4) <= 0) {
                break;
            }
            if (Short.toUnsignedInt(buf.getShort(pkg)) != TYPE_PACKAGE) {
                continue;
            }
            int pkgId = buf.getInt(pkg + 8);
            int pkgHeader = Short.toUnsignedInt(buf.getShort(pkg + 2));
            int pkgEnd = pkg + buf.getInt(pkg + 4);
            for (int c = pkg + pkgHeader; c + 8 <= pkgEnd; c += buf.getInt(c + 4)) {
                if (buf.getInt(c + 4) <= 0) {
                    break;
                }
                if (Short.toUnsignedInt(buf.getShort(c)) == TYPE_TYPE) {
                    scanType(c, pkgId, resIds, found);
                }
            }
        }
        return found;
    }

    private void scanType(int c, int pkgId, Set<Integer> resIds, Set<Integer> found) {
        int header = Short.toUnsignedInt(buf.getShort(c + 2));
        int typeId = Byte.toUnsignedInt(buf.get(c + 8));
        int flags = Byte.toUnsignedInt(buf.get(c + 9));
        int count = buf.getInt(c + 12);
        int entriesStart = c + buf.getInt(c + 16);
        int offsets = c + header;
        for (int i = 0; i < count; i++) {
            int entryId;
            int off;
            if ((flags & TYPE_FLAG_SPARSE) != 0) {
                entryId = Short.toUnsignedInt(buf.getShort(offsets + i * 4));
                off = Short.toUnsignedInt(buf.getShort(offsets + i * 4 + 2)) * 4;
            } else if ((flags & TYPE_FLAG_OFFSET16) != 0) {
                entryId = i;
                int o = Short.toUnsignedInt(buf.getShort(offsets + i * 2));
                if (o == 0xffff) {
                    continue;
                }
                off = o * 4;
            } else {
                entryId = i;
                off = buf.getInt(offsets + i * 4);
                if (off == NO_ENTRY) {
                    continue;
                }
            }
            int resId = (pkgId << 24) | (typeId << 16) | entryId;
            if (!resIds.contains(resId)) {
                continue;
            }
            int e = entriesStart + off;
            int entryFlags = Short.toUnsignedInt(buf.getShort(e + 2));
            if ((entryFlags & FLAG_COMPACT) != 0) {
                // Compact entry: key u16, flags u16 (value type in high byte), data u32.
                if ((entryFlags >>> 8) == VALUE_STRING) {
                    found.add(buf.getInt(e + 4));
                }
            } else if ((entryFlags & FLAG_COMPLEX) == 0) {
                int size = Short.toUnsignedInt(buf.getShort(e));
                int value = e + size;
                if (Byte.toUnsignedInt(buf.get(value + 3)) == VALUE_STRING) {
                    found.add(buf.getInt(value + 4));
                }
            }
        }
    }

    /** The string at a global-pool index. */
    public String string(int index) {
        return pool.get(index);
    }

    /**
     * Rewrites the given strings of the global pool.
     *
     * @return {@code true} if any string changed
     */
    public boolean rename(Set<Integer> indexes, UnaryOperator<String> fn) {
        boolean changed = false;
        for (int i : indexes) {
            String old = pool.get(i);
            String now = old == null ? null : fn.apply(old);
            if (now != null && !now.equals(old)) {
                pool.set(i, now);
                changed = true;
            }
        }
        return changed;
    }

    /** Serializes the table. */
    public byte[] toBytes() {
        byte[] newPool = pool.toBytes();
        int rest = buf.capacity() - poolEnd;
        ByteBuffer out = ByteBuffer.allocate(headerSize + newPool.length + rest)
                .order(ByteOrder.LITTLE_ENDIAN);
        byte[] header = new byte[headerSize];
        StringPool.readBytes(buf, 0, header);
        out.put(header);
        out.put(newPool);
        byte[] tail = new byte[rest];
        StringPool.readBytes(buf, poolEnd, tail);
        out.put(tail);
        out.putInt(4, out.capacity());
        return out.array();
    }
}
