package dev.rothy.cloner.dex;

import com.android.tools.smali.dexlib2.AccessFlags;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Field;
import com.android.tools.smali.dexlib2.iface.value.EncodedValue;
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef;
import com.android.tools.smali.dexlib2.immutable.ImmutableField;
import com.android.tools.smali.dexlib2.immutable.value.ImmutableBooleanEncodedValue;
import com.android.tools.smali.dexlib2.immutable.value.ImmutableDoubleEncodedValue;
import com.android.tools.smali.dexlib2.immutable.value.ImmutableStringEncodedValue;
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Builds the dex that is added to every clone: the prebuilt {@code Spoof}
 * runtime plus a {@code Cfg} class holding that clone's values.
 */
public final class RuntimeDex {
    /** Type descriptor of the generated configuration class. */
    public static final String CFG = "Ldev/rothy/rt/Cfg;";
    private static final String RESOURCE = "/dev/rothy/cloner/rothy_runtime.dex";

    private RuntimeDex() {
    }

    /**
     * Builds the runtime dex.
     *
     * @param values constant name (e.g. {@code ANDROID_ID}) to value; values
     *     may be String, Boolean or Double, and null Strings are skipped
     * @return dex bytes
     * @throws IOException if the bundled runtime cannot be read
     */
    public static byte[] build(Map<String, Object> values) throws IOException {
        DexBackedDexFile runtime = new DexBackedDexFile(Opcodes.forApi(21), readResource());
        DexPool pool = new DexPool(Opcodes.forApi(21));
        for (ClassDef c : runtime.getClasses()) {
            pool.internClass(c);
        }
        pool.internClass(configClass(values));
        MemoryDataStore store = new MemoryDataStore();
        pool.writeTo(store);
        return store.getData();
    }

    /** Lists the methods the bundled runtime provides, as "name(params)ret". */
    public static List<String> runtimeMethods() throws IOException {
        DexBackedDexFile runtime = new DexBackedDexFile(Opcodes.forApi(21), readResource());
        List<String> out = new ArrayList<>();
        for (ClassDef c : runtime.getClasses()) {
            for (com.android.tools.smali.dexlib2.iface.Method m : c.getMethods()) {
                out.add(c.getType() + "->" + m.getName() + "("
                        + String.join("", m.getParameterTypes()) + ")" + m.getReturnType());
            }
        }
        return out;
    }

    static ClassDef configClass(Map<String, Object> values) {
        List<Field> fields = new ArrayList<>();
        int flags = AccessFlags.PUBLIC.getValue() | AccessFlags.STATIC.getValue()
                | AccessFlags.FINAL.getValue();
        for (Map.Entry<String, Object> e : values.entrySet()) {
            Object v = e.getValue();
            String type;
            EncodedValue init;
            if (v instanceof Boolean) {
                type = "Z";
                init = ImmutableBooleanEncodedValue.forBoolean((Boolean) v);
            } else if (v instanceof Double) {
                type = "D";
                init = new ImmutableDoubleEncodedValue((Double) v);
            } else {
                type = "Ljava/lang/String;";
                init = v == null ? null : new ImmutableStringEncodedValue((String) v);
            }
            fields.add(new ImmutableField(CFG, e.getKey(), type, flags, init,
                    Collections.emptySet(), Collections.emptySet()));
        }
        return new ImmutableClassDef(CFG,
                AccessFlags.PUBLIC.getValue() | AccessFlags.FINAL.getValue(),
                "Ljava/lang/Object;", null, null, null, fields,
                Collections.emptyList());
    }

    private static byte[] readResource() throws IOException {
        try (InputStream in = RuntimeDex.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IOException("Bundled runtime missing: " + RESOURCE);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
