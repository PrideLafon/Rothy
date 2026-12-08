package dev.rothy.cloner.axml;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * An editable Android binary XML document, such as a compiled
 * {@code AndroidManifest.xml}.
 *
 * <p>Start-element nodes are decoded into {@link Element}s so their
 * attributes can be changed, added or removed; every other chunk is kept as
 * raw bytes.
 */
public final class AxmlDocument {
    private static final int RES_XML_TYPE = 0x0003;
    private static final int RES_XML_RESOURCE_MAP_TYPE = 0x0180;
    private static final int RES_XML_START_ELEMENT_TYPE = 0x0102;
    private static final int RES_XML_END_ELEMENT_TYPE = 0x0103;

    /** Android typed-value type for a plain string. */
    public static final int TYPE_STRING = 0x03;
    /** Android typed-value type for a resource reference. */
    public static final int TYPE_REFERENCE = 0x01;
    /** Android typed-value type for an int boolean. */
    public static final int TYPE_INT_BOOLEAN = 0x12;
    /** Typed-value type of an {@code #AARRGGBB} color literal. */
    public static final int TYPE_INT_COLOR_ARGB8 = 0x1c;

    private final StringPool pool;
    private int[] resourceMap;
    private final List<Object> nodes;

    private AxmlDocument(StringPool pool, int[] resourceMap, List<Object> nodes) {
        this.pool = pool;
        this.resourceMap = resourceMap;
        this.nodes = nodes;
    }

    /**
     * Parses a binary XML document.
     *
     * @param bytes the AXML bytes
     * @return the parsed document
     * @throws IllegalArgumentException if the data is not binary XML
     */
    public static AxmlDocument parse(byte[] bytes) {
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (bytes.length < 8 || Short.toUnsignedInt(buf.getShort(0)) != RES_XML_TYPE) {
            throw new IllegalArgumentException("Not a binary XML document");
        }
        int headerSize = Short.toUnsignedInt(buf.getShort(2));
        // Some protectors put a bogus total size here; trust the array.
        int end = bytes.length;

        StringPool pool = null;
        int[] resMap = new int[0];
        List<Object> nodes = new ArrayList<>();
        int pos = headerSize;
        while (pos + 8 <= end) {
            int type = Short.toUnsignedInt(buf.getShort(pos));
            int chunkHeader = Short.toUnsignedInt(buf.getShort(pos + 2));
            int size = buf.getInt(pos + 4);
            if (size < 8 || pos + size > end) {
                throw new IllegalArgumentException("Corrupt chunk at " + pos);
            }
            if (type == StringPool.TYPE && pool == null) {
                pool = StringPool.parse(buf, pos);
            } else if (type == RES_XML_RESOURCE_MAP_TYPE) {
                resMap = new int[(size - chunkHeader) / 4];
                for (int i = 0; i < resMap.length; i++) {
                    resMap[i] = buf.getInt(pos + chunkHeader + i * 4);
                }
            } else if (type == RES_XML_START_ELEMENT_TYPE) {
                nodes.add(Element.parse(buf, pos, chunkHeader));
            } else {
                nodes.add(Arrays.copyOfRange(bytes, pos, pos + size));
            }
            pos += size;
        }
        if (pool == null) {
            throw new IllegalArgumentException("Binary XML has no string pool");
        }
        return new AxmlDocument(pool, resMap, nodes);
    }

    /** Serializes the document. */
    public byte[] toBytes() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] poolBytes = pool.toBytes();
        body.write(poolBytes, 0, poolBytes.length);
        if (resourceMap.length > 0) {
            ByteBuffer rm = ByteBuffer.allocate(8 + resourceMap.length * 4)
                    .order(ByteOrder.LITTLE_ENDIAN);
            rm.putShort((short) RES_XML_RESOURCE_MAP_TYPE);
            rm.putShort((short) 8);
            rm.putInt(rm.capacity());
            for (int id : resourceMap) {
                rm.putInt(id);
            }
            body.write(rm.array(), 0, rm.capacity());
        }
        for (Object node : nodes) {
            byte[] b = node instanceof Element ? ((Element) node).toBytes()
                    : node instanceof EndElement ? ((EndElement) node).toBytes()
                    : (byte[]) node;
            body.write(b, 0, b.length);
        }
        ByteBuffer out = ByteBuffer.allocate(8 + body.size())
                .order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) RES_XML_TYPE);
        out.putShort((short) 8);
        out.putInt(out.capacity());
        out.put(body.toByteArray());
        return out.array();
    }

    /** The document's string pool. */
    public StringPool pool() {
        return pool;
    }

    /** All start elements in document order. */
    public List<Element> elements() {
        List<Element> out = new ArrayList<>();
        for (Object n : nodes) {
            if (n instanceof Element) {
                out.add((Element) n);
            }
        }
        return out;
    }

    /**
     * Returns each element's depth-first parent, as an index into
     * {@link #elements()}, or -1 for the root.
     */
    public int[] parents() {
        List<Integer> parents = new ArrayList<>();
        List<Integer> stack = new ArrayList<>();
        int elementIndex = 0;
        for (Object n : nodes) {
            if (n instanceof Element) {
                parents.add(stack.isEmpty() ? -1 : stack.get(stack.size() - 1));
                stack.add(elementIndex++);
            } else {
                byte[] raw = n instanceof EndElement ? ((EndElement) n).raw : (byte[]) n;
                int type = (raw[0] & 0xff) | ((raw[1] & 0xff) << 8);
                if (type == RES_XML_END_ELEMENT_TYPE && !stack.isEmpty()) {
                    stack.remove(stack.size() - 1);
                }
            }
        }
        return parents.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Local name of an element. */
    public String nameOf(Element e) {
        return pool.get(e.name);
    }

    /** Android resource ID of an attribute's name, or 0 if unmapped. */
    public int resIdOf(Attribute a) {
        return a.name >= 0 && a.name < resourceMap.length ? resourceMap[a.name] : 0;
    }

    /**
     * Finds an attribute by Android resource ID, falling back to its plain
     * name (for documents whose names were obfuscated or lack a map).
     *
     * @param e the element
     * @param resId the android:attr ID, e.g. {@code 0x01010003}
     * @param name the attribute's local name, e.g. {@code "name"}
     * @return the attribute, or {@code null}
     */
    public Attribute find(Element e, int resId, String name) {
        for (Attribute a : e.attributes) {
            if (resId != 0 && resIdOf(a) == resId) {
                return a;
            }
        }
        for (Attribute a : e.attributes) {
            if (resIdOf(a) == 0 && name.equals(pool.get(a.name))) {
                return a;
            }
        }
        return null;
    }

    /** String value of an attribute, or {@code null} if it is not a string. */
    public String stringValue(Attribute a) {
        if (a == null) {
            return null;
        }
        if (a.type == TYPE_STRING) {
            return pool.get(a.data);
        }
        return a.rawValue >= 0 ? pool.get(a.rawValue) : null;
    }

    /** Sets an attribute to a plain string value. */
    public void setString(Attribute a, String value) {
        int idx = pool.intern(value, resourceMap.length);
        a.rawValue = idx;
        a.type = TYPE_STRING;
        a.data = idx;
    }

    /**
     * Adds an {@code android:}-namespaced string attribute to an element.
     *
     * @param e the element
     * @param resId the android:attr resource ID
     * @param name the attribute's local name
     * @param value the string value
     * @return the new attribute
     */
    public Attribute addAndroidString(Element e, int resId, String name, String value) {
        int nameIdx = nameIndexFor(resId, name);
        int nsIdx = androidNamespaceIndex();
        Attribute a = new Attribute(nsIdx, nameIdx, -1, TYPE_STRING, 0);
        setString(a, value);
        // aapt keeps attributes sorted by resource ID; Android relies on it.
        int insertAt = 0;
        while (insertAt < e.attributes.size()
                && Integer.compareUnsigned(resIdOf(e.attributes.get(insertAt)), resId) < 0) {
            insertAt++;
        }
        e.insertAttribute(insertAt, a);
        return a;
    }

    /**
     * Adds an {@code android:}-namespaced boolean attribute to an element.
     *
     * @param e the element
     * @param resId the android:attr resource ID
     * @param name the attribute's local name
     * @param value the value
     * @return the new attribute
     */
    public Attribute addAndroidBoolean(Element e, int resId, String name, boolean value) {
        Attribute a = addAndroidString(e, resId, name, "");
        a.rawValue = -1;
        a.type = TYPE_INT_BOOLEAN;
        a.data = value ? -1 : 0;
        return a;
    }

    /** Makes an existing attribute a boolean literal. */
    public void setBoolean(Attribute a, boolean value) {
        a.rawValue = -1;
        a.type = TYPE_INT_BOOLEAN;
        a.data = value ? -1 : 0;
    }

    /** Makes an attribute a color literal, e.g. a drawable that is a plain color. */
    public void setColor(Attribute a, int argb) {
        a.rawValue = -1;
        a.type = TYPE_INT_COLOR_ARGB8;
        a.data = argb;
    }

    /**
     * Adds a new, empty child element as the first child of {@code parent}.
     *
     * @param parent the parent element
     * @param tag the new element's name, e.g. {@code "provider"}
     * @return the new element
     */
    public Element insertChild(Element parent, String tag) {
        int at = nodes.indexOf(parent);
        if (at < 0) {
            throw new IllegalArgumentException("parent is not in this document");
        }
        Element child = new Element();
        child.lineNumber = parent.lineNumber;
        child.comment = -1;
        child.ns = -1;
        child.name = pool.intern(tag, resourceMap.length);
        ByteBuffer end = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        end.putShort((short) RES_XML_END_ELEMENT_TYPE);
        end.putShort((short) 16);
        end.putInt(24);
        end.putInt(parent.lineNumber);
        end.putInt(-1);
        end.putInt(-1);
        end.putInt(child.name);
        nodes.add(at + 1, child);
        nodes.add(at + 2, new EndElement(end.array(), child));
        return child;
    }

    private int nameIndexFor(int resId, String name) {
        for (int i = 0; i < resourceMap.length; i++) {
            if (resourceMap[i] == resId) {
                return i;
            }
        }
        // Attribute names that carry resource IDs must sit inside the
        // resource-map range, so the name is inserted at the map's end and
        // every string reference at or after that index is shifted by one.
        int idx = resourceMap.length;
        pool.insertAt(idx, name);
        resourceMap = Arrays.copyOf(resourceMap, idx + 1);
        resourceMap[idx] = resId;
        for (int i = 0; i < nodes.size(); i++) {
            Object n = nodes.get(i);
            if (n instanceof Element) {
                ((Element) n).shiftStrings(idx);
            } else if (n instanceof EndElement) {
                continue; // takes its name from its start element
            } else {
                shiftRawNode((byte[]) n, idx);
            }
        }
        return idx;
    }

    private static int shift(int ref, int from) {
        return ref >= from ? ref + 1 : ref;
    }

    /** Shifts string references inside a raw (non start-element) node. */
    private static void shiftRawNode(byte[] raw, int from) {
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int type = Short.toUnsignedInt(b.getShort(0));
        int header = Short.toUnsignedInt(b.getShort(2));
        if (type < 0x0100 || type > 0x017f) {
            return;
        }
        b.putInt(12, shift(b.getInt(12), from)); // comment
        int ext = header;
        if (type == 0x0100 || type == 0x0101 || type == RES_XML_END_ELEMENT_TYPE) {
            b.putInt(ext, shift(b.getInt(ext), from));
            b.putInt(ext + 4, shift(b.getInt(ext + 4), from));
        } else if (type == 0x0104) { // CDATA
            b.putInt(ext, shift(b.getInt(ext), from));
            if (Byte.toUnsignedInt(b.get(ext + 7)) == TYPE_STRING) {
                b.putInt(ext + 8, shift(b.getInt(ext + 8), from));
            }
        }
    }

    private int androidNamespaceIndex() {
        String uri = "http://schemas.android.com/apk/res/android";
        for (int i = 0; i < pool.size(); i++) {
            if (uri.equals(pool.get(i))) {
                return i;
            }
        }
        throw new IllegalStateException("android namespace missing");
    }

    // ---- node types -------------------------------------------------------------

    /** A decoded start-element node. */
    public static final class Element {
        int lineNumber;
        int comment;
        int ns;
        int name;
        int idIndex;
        int classIndex;
        int styleIndex;
        final List<Attribute> attributes = new ArrayList<>();

        static Element parse(ByteBuffer buf, int start, int headerSize) {
            Element e = new Element();
            e.lineNumber = buf.getInt(start + 8);
            e.comment = buf.getInt(start + 12);
            int ext = start + headerSize;
            e.ns = buf.getInt(ext);
            e.name = buf.getInt(ext + 4);
            int attrStart = Short.toUnsignedInt(buf.getShort(ext + 8));
            int attrSize = Short.toUnsignedInt(buf.getShort(ext + 10));
            int count = Short.toUnsignedInt(buf.getShort(ext + 12));
            e.idIndex = Short.toUnsignedInt(buf.getShort(ext + 14));
            e.classIndex = Short.toUnsignedInt(buf.getShort(ext + 16));
            e.styleIndex = Short.toUnsignedInt(buf.getShort(ext + 18));
            for (int i = 0; i < count; i++) {
                int at = ext + attrStart + i * attrSize;
                e.attributes.add(new Attribute(buf.getInt(at), buf.getInt(at + 4),
                        buf.getInt(at + 8), Byte.toUnsignedInt(buf.get(at + 15)),
                        buf.getInt(at + 16)));
            }
            return e;
        }

        byte[] toBytes() {
            int size = 16 + 20 + attributes.size() * 20;
            ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
            out.putShort((short) RES_XML_START_ELEMENT_TYPE);
            out.putShort((short) 16);
            out.putInt(size);
            out.putInt(lineNumber);
            out.putInt(comment);
            out.putInt(ns);
            out.putInt(name);
            out.putShort((short) 20);
            out.putShort((short) 20);
            out.putShort((short) attributes.size());
            out.putShort((short) idIndex);
            out.putShort((short) classIndex);
            out.putShort((short) styleIndex);
            for (Attribute a : attributes) {
                out.putInt(a.ns);
                out.putInt(a.name);
                out.putInt(a.rawValue);
                out.putShort((short) 8);
                out.put((byte) 0);
                out.put((byte) a.type);
                out.putInt(a.data);
            }
            return out.array();
        }

        void shiftStrings(int from) {
            comment = shift(comment, from);
            ns = shift(ns, from);
            name = shift(name, from);
            for (Attribute a : attributes) {
                a.ns = shift(a.ns, from);
                a.name = shift(a.name, from);
                a.rawValue = shift(a.rawValue, from);
                if (a.type == TYPE_STRING) {
                    a.data = shift(a.data, from);
                }
            }
        }

        /** This element's attributes (read-only view). */
        public List<Attribute> attributes() {
            return java.util.Collections.unmodifiableList(attributes);
        }

        /** Removes an attribute, keeping the special index fields valid. */
        public void removeAttribute(Attribute a) {
            int i = attributes.indexOf(a);
            if (i < 0) {
                return;
            }
            attributes.remove(i);
            int oneBased = i + 1;
            idIndex = shiftOnRemove(idIndex, oneBased);
            classIndex = shiftOnRemove(classIndex, oneBased);
            styleIndex = shiftOnRemove(styleIndex, oneBased);
        }

        void insertAttribute(int i, Attribute a) {
            attributes.add(i, a);
            int oneBased = i + 1;
            if (idIndex >= oneBased) {
                idIndex++;
            }
            if (classIndex >= oneBased) {
                classIndex++;
            }
            if (styleIndex >= oneBased) {
                styleIndex++;
            }
        }

        private static int shiftOnRemove(int index, int removed) {
            if (index == removed) {
                return 0;
            }
            return index > removed ? index - 1 : index;
        }
    }

    /** End node of an element added by {@link #insertChild}. */
    private static final class EndElement {
        final byte[] raw;
        final Element start;

        EndElement(byte[] raw, Element start) {
            this.raw = raw;
            this.start = start;
        }

        byte[] toBytes() {
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).putInt(20, start.name);
            return raw;
        }
    }

    /** One attribute of an element. */
    public static final class Attribute {
        int ns;
        int name;
        int rawValue;
        int type;
        int data;

        Attribute(int ns, int name, int rawValue, int type, int data) {
            this.ns = ns;
            this.name = name;
            this.rawValue = rawValue;
            this.type = type;
            this.data = data;
        }

        /** Typed-value type, e.g. {@link #TYPE_STRING}. */
        public int type() {
            return type;
        }

        /** Raw typed-value data. */
        public int data() {
            return data;
        }
    }
}
