package dev.rothy.cloner.dex;

import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.builder.BuilderInstruction;
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11x;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction31c;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.MethodImplementation;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c;
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc;
import com.android.tools.smali.dexlib2.iface.reference.FieldReference;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.android.tools.smali.dexlib2.iface.reference.Reference;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference;
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Rewrites a {@code classes.dex}: redirects spoofed API accesses to the
 * runtime and replaces hard-coded provider authorities and permission
 * names with the clone's versions.
 */
public final class DexPatcher {
    private final Map<String, Hook> methodHooks = new HashMap<>();
    private final Map<String, Hook> fieldHooks = new HashMap<>();
    private final Map<String, String> renames;

    /** Counts of what was changed, keyed by a readable label. */
    public final Map<String, Integer> stats = new TreeMap<>();

    /**
     * Creates a patcher.
     *
     * @param groups hook groups to apply
     * @param renames exact string replacements (authorities, permissions)
     */
    public DexPatcher(Set<Hook.Group> groups, Map<String, String> renames) {
        for (Hook h : Hook.ALL) {
            if (!groups.contains(h.group)) {
                continue;
            }
            if (h.kind == Hook.Kind.STATIC_FIELD) {
                fieldHooks.put(h.owner + "->" + h.name, h);
            } else {
                methodHooks.put(h.key(), h);
            }
        }
        this.renames = renames;
    }

    /**
     * Patches one dex file.
     *
     * @param dex the dex bytes
     * @return the patched dex, or the same array if nothing matched
     * @throws IOException if writing fails
     */
    public byte[] patch(byte[] dex) throws IOException {
        int version = Integer.parseInt(new String(dex, 4, 3, "US-ASCII"));
        Opcodes opcodes = Opcodes.forDexVersion(version);
        DexBackedDexFile file = new DexBackedDexFile(opcodes, dex);

        List<ClassDef> out = new ArrayList<>();
        boolean changed = false;
        for (ClassDef cls : file.getClasses()) {
            ClassDef patched = patchClass(cls);
            changed |= patched != cls;
            out.add(patched);
        }
        if (!changed) {
            return dex;
        }
        DexPool pool = new DexPool(opcodes);
        for (ClassDef cls : out) {
            pool.internClass(cls);
        }
        MemoryDataStore store = new MemoryDataStore();
        pool.writeTo(store);
        return java.util.Arrays.copyOf(store.getData(), store.getSize());
    }

    private ClassDef patchClass(ClassDef cls) {
        List<Method> methods = new ArrayList<>();
        boolean changed = false;
        for (Method m : cls.getMethods()) {
            MethodImplementation impl = m.getImplementation();
            if (impl == null || !needsPatch(impl)) {
                methods.add(m);
                continue;
            }
            MutableMethodImplementation mut = new MutableMethodImplementation(impl);
            rewrite(mut);
            methods.add(new ImmutableMethod(m.getDefiningClass(), m.getName(),
                    m.getParameters(), m.getReturnType(), m.getAccessFlags(),
                    m.getAnnotations(), m.getHiddenApiRestrictions(), mut));
            changed = true;
        }
        if (!changed) {
            return cls;
        }
        return new ImmutableClassDef(cls.getType(), cls.getAccessFlags(),
                cls.getSuperclass(), cls.getInterfaces(), cls.getSourceFile(),
                cls.getAnnotations(), cls.getFields(), methods);
    }

    private boolean needsPatch(MethodImplementation impl) {
        for (Instruction insn : impl.getInstructions()) {
            if (match(insn) != null) {
                return true;
            }
        }
        return false;
    }

    /** Returns a non-null tag if the instruction must be rewritten. */
    private Object match(Instruction insn) {
        if (!(insn instanceof ReferenceInstruction)) {
            return null;
        }
        Reference ref = ((ReferenceInstruction) insn).getReference();
        Opcode op = insn.getOpcode();
        if (ref instanceof StringReference) {
            String s = ((StringReference) ref).getString();
            return replacementString(s);
        }
        if (op == Opcode.SGET_OBJECT && ref instanceof FieldReference) {
            FieldReference f = (FieldReference) ref;
            return fieldHooks.get(f.getDefiningClass() + "->" + f.getName());
        }
        if (ref instanceof MethodReference) {
            Hook h = methodHooks.get(methodKey((MethodReference) ref));
            if (h == null) {
                return null;
            }
            boolean isStatic = op == Opcode.INVOKE_STATIC || op == Opcode.INVOKE_STATIC_RANGE;
            boolean isVirtual = op == Opcode.INVOKE_VIRTUAL
                    || op == Opcode.INVOKE_VIRTUAL_RANGE;
            if (h.kind == Hook.Kind.STATIC_CALL ? isStatic : isVirtual) {
                return h;
            }
        }
        return null;
    }

    private String replacementString(String s) {
        String exact = renames.get(s);
        if (exact != null) {
            return exact;
        }
        if (s.startsWith("content://")) {
            for (Map.Entry<String, String> e : renames.entrySet()) {
                String prefix = "content://" + e.getKey();
                if (s.equals(prefix) || s.startsWith(prefix + "/")) {
                    return "content://" + e.getValue() + s.substring(prefix.length());
                }
            }
        }
        return null;
    }

    private static String methodKey(MethodReference m) {
        StringBuilder sb = new StringBuilder(m.getDefiningClass()).append("->")
                .append(m.getName()).append('(');
        for (CharSequence p : m.getParameterTypes()) {
            sb.append(p);
        }
        return sb.append(')').append(m.getReturnType()).toString();
    }

    private void rewrite(MutableMethodImplementation mut) {
        List<BuilderInstruction> insns = mut.getInstructions();
        for (int i = 0; i < insns.size(); i++) {
            Instruction insn = insns.get(i);
            Object tag = match(insn);
            if (tag == null) {
                continue;
            }
            if (tag instanceof String) {
                int reg = ((OneRegisterInstruction) insn).getRegisterA();
                mut.replaceInstruction(i, new BuilderInstruction31c(
                        Opcode.CONST_STRING_JUMBO, reg,
                        new ImmutableStringReference((String) tag)));
                count("string replaced");
                continue;
            }
            Hook h = (Hook) tag;
            ImmutableMethodReference target = new ImmutableMethodReference(
                    Hook.SPOOF, h.hookName, h.hookParams(), h.returnType);
            if (h.kind == Hook.Kind.STATIC_FIELD) {
                int reg = ((OneRegisterInstruction) insn).getRegisterA();
                mut.replaceInstruction(i, new BuilderInstruction35c(
                        Opcode.INVOKE_STATIC, 0, 0, 0, 0, 0, 0, target));
                mut.addInstruction(i + 1, new BuilderInstruction11x(
                        Opcode.MOVE_RESULT_OBJECT, reg));
                i++;
            } else if (insn instanceof Instruction35c) {
                Instruction35c c = (Instruction35c) insn;
                mut.replaceInstruction(i, new BuilderInstruction35c(Opcode.INVOKE_STATIC,
                        c.getRegisterCount(), c.getRegisterC(), c.getRegisterD(),
                        c.getRegisterE(), c.getRegisterF(), c.getRegisterG(), target));
            } else {
                Instruction3rc r = (Instruction3rc) insn;
                mut.replaceInstruction(i, new BuilderInstruction3rc(
                        Opcode.INVOKE_STATIC_RANGE, r.getStartRegister(),
                        r.getRegisterCount(), target));
            }
            count(h.owner.substring(h.owner.lastIndexOf('/') + 1).replace(";", "")
                    + "." + h.name);
        }
    }

    private void count(String label) {
        stats.merge(label, 1, Integer::sum);
    }
}
