package dev.rothy.cloner.axml;

import dev.rothy.cloner.axml.AxmlDocument.Attribute;
import dev.rothy.cloner.axml.AxmlDocument.Element;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rewrites a compiled {@code AndroidManifest.xml} so the app installs as a
 * separate package next to the original.
 *
 * <p>What changes:
 * <ul>
 *   <li>{@code package} becomes the clone's package;</li>
 *   <li>relative class names ({@code .Main}) are expanded against the
 *       <em>original</em> package, because the code keeps its class names;</li>
 *   <li>content-provider authorities and app-defined permissions are renamed
 *       so they do not clash with the original app or other clones;</li>
 *   <li>task affinities and global process names follow the new package;</li>
 *   <li>{@code sharedUserId} is dropped (clones cannot share a user ID);</li>
 *   <li>optionally, the launcher label is replaced.</li>
 * </ul>
 */
public final class ManifestPatcher {
    static final int ATTR_LABEL = 0x01010001;
    static final int ATTR_NAME = 0x01010003;
    static final int ATTR_MANAGE_SPACE_ACTIVITY = 0x01010004;
    static final int ATTR_PERMISSION = 0x01010006;
    static final int ATTR_READ_PERMISSION = 0x01010007;
    static final int ATTR_WRITE_PERMISSION = 0x01010008;
    static final int ATTR_PERMISSION_GROUP = 0x0101000a;
    static final int ATTR_SHARED_USER_ID = 0x0101000b;
    static final int ATTR_EXPORTED = 0x01010010;
    static final int ATTR_PROCESS = 0x01010011;
    static final int ATTR_TASK_AFFINITY = 0x01010012;
    static final int ATTR_AUTHORITIES = 0x01010018;
    static final int ATTR_TARGET_PACKAGE = 0x01010021;
    static final int ATTR_VALUE = 0x01010024;
    static final int ATTR_TARGET_ACTIVITY = 0x01010202;
    static final int ATTR_BACKUP_AGENT = 0x0101027f;
    static final int ATTR_PARENT_ACTIVITY_NAME = 0x010103a7;

    private static final Set<String> COMPONENTS = new HashSet<>(Arrays.asList(
            "application", "activity", "activity-alias", "service", "receiver",
            "provider", "instrumentation"));
    private static final Set<String> PERMISSION_DEFS = new HashSet<>(Arrays.asList(
            "permission", "permission-tree", "permission-group"));
    private static final Set<String> PERMISSION_USES = new HashSet<>(Arrays.asList(
            "uses-permission", "uses-permission-sdk-23", "uses-permission-sdk-m"));

    /** Class name of the crash catcher in the injected runtime. */
    public static final String CRASH_CATCHER = "dev.rothy.rt.CrashCatcher";
    /** Package of the Rothy app, which receives crash reports. */
    public static final String ROTHY_PACKAGE = "dev.rothy.app";

    static final int ATTR_ALLOW_BACKUP = 0x01010280;
    static final int ATTR_HAS_FRAGILE_USER_DATA = 0x0101059a;
    static final int ATTR_ICON = 0x01010002;
    static final int ATTR_ROUND_ICON = 0x0101052c;

    private ManifestPatcher() {
    }

    /** Result of patching one manifest. */
    public static final class Result {
        /** The patched manifest bytes. */
        public final byte[] manifest;
        /** The original package name. */
        public final String oldPackage;
        /** Exact-string renames (authorities, permissions) for code patching. */
        public final Map<String, String> renames;
        /** Human-readable log of what changed. */
        public final List<String> log;
        /**
         * String resources used as provider authorities
         * ({@code @string/...}); rename them in {@code resources.arsc}.
         */
        public final Set<Integer> authorityResources = new TreeSet<>();
        /** The app's icon and round icon resources, for recoloring. */
        public final Set<Integer> iconResources = new TreeSet<>();
        /** Literal provider authorities that were renamed, old to new. */
        public final Map<String, String> authorities = new LinkedHashMap<>();

        Result(byte[] manifest, String oldPackage, Map<String, String> renames,
                List<String> log) {
            this.manifest = manifest;
            this.oldPackage = oldPackage;
            this.renames = renames;
            this.log = log;
        }
    }

    /**
     * Reads the package name without changing anything.
     *
     * @param manifest compiled manifest bytes
     * @return the package name
     */
    public static String packageName(byte[] manifest) {
        AxmlDocument doc = AxmlDocument.parse(manifest);
        return doc.stringValue(packageAttr(doc, doc.elements().get(0)));
    }

    /**
     * Returns the split name of a split APK's manifest, or {@code null} for
     * a base APK.
     *
     * @param manifest compiled manifest bytes
     * @return the split name or null
     */
    public static String splitName(byte[] manifest) {
        AxmlDocument doc = AxmlDocument.parse(manifest);
        for (Attribute a : doc.elements().get(0).attributes()) {
            if (doc.resIdOf(a) == 0 && "split".equals(doc.pool().get(a.name))) {
                return doc.stringValue(a);
            }
        }
        return null;
    }

    /**
     * Patches a manifest.
     *
     * @param manifest compiled manifest bytes (base or split APK)
     * @param newPackage the clone's package name
     * @param label new launcher label, or {@code null} to keep it
     * @param isBase {@code true} for the base APK; labels are only added there
     * @return the result
     */
    public static Result patch(byte[] manifest, String newPackage, String label,
            boolean isBase) {
        return patch(manifest, newPackage, label, isBase, false);
    }

    /**
     * Patches a manifest, optionally registering the crash catcher.
     *
     * @param manifest compiled manifest bytes (base or split APK)
     * @param newPackage the clone's package name
     * @param label new launcher label, or {@code null} to keep it
     * @param isBase {@code true} for the base APK
     * @param crashCatcher register {@link #CRASH_CATCHER} (base APK only)
     * @return the result
     */
    public static Result patch(byte[] manifest, String newPackage, String label,
            boolean isBase, boolean crashCatcher) {
        return patch(manifest, newPackage, label, isBase, crashCatcher, false);
    }

    /**
     * Patches a manifest.
     *
     * @param noBackup turn off Android backup and "keep app data" for the
     *     clone, so a clone reinstalled under the same name starts empty
     *     instead of getting the old clone's data (and logins) back
     */
    public static Result patch(byte[] manifest, String newPackage, String label,
            boolean isBase, boolean crashCatcher, boolean noBackup) {
        AxmlDocument doc = AxmlDocument.parse(manifest);
        List<Element> els = doc.elements();
        int[] parents = doc.parents();
        List<String> log = new ArrayList<>();
        Map<String, String> renames = new LinkedHashMap<>();
        Set<Integer> authorityRefs = new TreeSet<>();
        Map<String, String> authorities = new LinkedHashMap<>();

        Element root = els.get(0);
        if (!"manifest".equals(doc.nameOf(root))) {
            throw new IllegalArgumentException("Root element is not <manifest>");
        }
        Attribute pkgAttr = packageAttr(doc, root);
        String oldPkg = doc.stringValue(pkgAttr);
        if (oldPkg == null) {
            throw new IllegalArgumentException("Manifest has no package");
        }
        doc.setString(pkgAttr, newPackage);
        log.add("package: " + oldPkg + " -> " + newPackage);

        Attribute shared = doc.find(root, ATTR_SHARED_USER_ID, "sharedUserId");
        if (shared != null) {
            root.removeAttribute(shared);
            log.add("removed sharedUserId " + doc.stringValue(shared));
        }

        // Pass 1: permissions the app defines get unique names.
        for (Element e : els) {
            if (PERMISSION_DEFS.contains(doc.nameOf(e))) {
                Attribute a = doc.find(e, ATTR_NAME, "name");
                String v = doc.stringValue(a);
                if (v != null) {
                    String nv = renamePrefixed(v, oldPkg, newPackage);
                    renames.put(v, nv);
                    doc.setString(a, nv);
                    log.add("permission: " + v + " -> " + nv);
                }
            }
        }

        // Pass 2: everything else.
        for (int i = 0; i < els.size(); i++) {
            Element e = els.get(i);
            String tag = doc.nameOf(e);
            if (insideQueries(doc, els, parents, i)) {
                continue; // <queries> describes other apps; leave it alone.
            }
            if (COMPONENTS.contains(tag)) {
                expandClass(doc, e, ATTR_NAME, "name", oldPkg);
                expandClass(doc, e, ATTR_BACKUP_AGENT, "backupAgent", oldPkg);
                expandClass(doc, e, ATTR_MANAGE_SPACE_ACTIVITY,
                        "manageSpaceActivity", oldPkg);
                expandClass(doc, e, ATTR_PARENT_ACTIVITY_NAME,
                        "parentActivityName", oldPkg);
                expandClass(doc, e, ATTR_TARGET_ACTIVITY, "targetActivity", oldPkg);
                renameScoped(doc, e, ATTR_TASK_AFFINITY, "taskAffinity",
                        oldPkg, newPackage, log);
                renameScoped(doc, e, ATTR_PROCESS, "process", oldPkg, newPackage, log);
            }
            if ("provider".equals(tag)) {
                renameAuthorities(doc, e, oldPkg, newPackage, authorities, log, authorityRefs);
                renames.putAll(authorities);
            }
            if ("instrumentation".equals(tag)) {
                Attribute t = doc.find(e, ATTR_TARGET_PACKAGE, "targetPackage");
                if (oldPkg.equals(doc.stringValue(t))) {
                    doc.setString(t, newPackage);
                }
            }
            if ("meta-data".equals(tag)) {
                Attribute n = doc.find(e, ATTR_NAME, "name");
                if ("android.support.PARENT_ACTIVITY".equals(doc.stringValue(n))) {
                    expandClass(doc, e, ATTR_VALUE, "value", oldPkg);
                }
            }
            if (PERMISSION_USES.contains(tag)) {
                applyRename(doc, doc.find(e, ATTR_NAME, "name"), renames);
            }
            applyRename(doc, doc.find(e, ATTR_PERMISSION, "permission"), renames);
            applyRename(doc, doc.find(e, ATTR_READ_PERMISSION, "readPermission"), renames);
            applyRename(doc, doc.find(e, ATTR_WRITE_PERMISSION, "writePermission"), renames);
            if (PERMISSION_DEFS.contains(tag)) {
                applyRename(doc, doc.find(e, ATTR_PERMISSION_GROUP, "permissionGroup"),
                        renames);
            }
        }

        if (label != null) {
            relabel(doc, els, parents, label, isBase, log);
        }
        if (crashCatcher && isBase) {
            addCrashCatcher(doc, root, newPackage, log);
        }
        if (noBackup && isBase) {
            for (Element e : els) {
                if ("application".equals(doc.nameOf(e))) {
                    setBoolean(doc, e, ATTR_ALLOW_BACKUP, "allowBackup", false);
                    setBoolean(doc, e, ATTR_HAS_FRAGILE_USER_DATA, "hasFragileUserData", false);
                    log.add("backup off: a reinstalled clone starts empty");
                }
            }
        }
        Result result = new Result(doc.toBytes(), oldPkg, renames, log);
        result.authorityResources.addAll(authorityRefs);
        result.authorities.putAll(authorities);
        for (Element e : els) {
            if ("application".equals(doc.nameOf(e))) {
                for (int id : new int[] {ATTR_ICON, ATTR_ROUND_ICON}) {
                    Attribute a = doc.find(e, id, id == ATTR_ICON ? "icon" : "roundIcon");
                    if (a != null && a.type() == AxmlDocument.TYPE_REFERENCE) {
                        result.iconResources.add(a.data());
                    }
                }
            }
        }
        return result;
    }

    /**
     * Registers the runtime's crash catcher as a provider, and declares the
     * Rothy app in {@code <queries>} so the clone may send reports to it on
     * Android 11 and later.
     */
    private static void setBoolean(AxmlDocument doc, Element e, int resId, String name,
            boolean value) {
        Attribute a = doc.find(e, resId, name);
        if (a != null) {
            doc.setBoolean(a, value);
        } else {
            doc.addAndroidBoolean(e, resId, name, value);
        }
    }

    private static void addCrashCatcher(AxmlDocument doc, Element root, String newPkg,
            List<String> log) {
        Element app = null;
        for (Element e : doc.elements()) {
            if ("application".equals(doc.nameOf(e))) {
                app = e;
                break;
            }
        }
        if (app == null) {
            log.add("WARNING: no <application>; crash reporter not added");
            return;
        }
        Element provider = doc.insertChild(app, "provider");
        doc.addAndroidString(provider, ATTR_NAME, "name", CRASH_CATCHER);
        doc.addAndroidBoolean(provider, ATTR_EXPORTED, "exported", false);
        doc.addAndroidString(provider, ATTR_AUTHORITIES, "authorities",
                newPkg + ".rothy.crashcatcher");

        Element queries = doc.insertChild(root, "queries");
        Element pkg = doc.insertChild(queries, "package");
        doc.addAndroidString(pkg, ATTR_NAME, "name", ROTHY_PACKAGE);
        log.add("added Rothy startup provider (crash reports, language, time zone)");
    }

    private static Attribute packageAttr(AxmlDocument doc, Element root) {
        for (Attribute a : root.attributes()) {
            if (doc.resIdOf(a) == 0 && "package".equals(doc.pool().get(a.name))) {
                return a;
            }
        }
        throw new IllegalArgumentException("<manifest> has no package attribute");
    }

    private static boolean insideQueries(AxmlDocument doc, List<Element> els,
            int[] parents, int index) {
        for (int p = parents[index]; p >= 0; p = parents[p]) {
            if ("queries".equals(doc.nameOf(els.get(p)))) {
                return true;
            }
        }
        return false;
    }

    /** Makes a class name absolute against the original package. */
    private static void expandClass(AxmlDocument doc, Element e, int resId,
            String name, String oldPkg) {
        Attribute a = doc.find(e, resId, name);
        String v = doc.stringValue(a);
        if (v == null || v.isEmpty() || a.type() != AxmlDocument.TYPE_STRING) {
            return;
        }
        if (v.startsWith(".")) {
            doc.setString(a, oldPkg + v);
        } else if (v.indexOf('.') < 0) {
            doc.setString(a, oldPkg + "." + v);
        }
    }

    /** Renames affinity/process values that are scoped to the old package. */
    private static void renameScoped(AxmlDocument doc, Element e, int resId,
            String name, String oldPkg, String newPkg, List<String> log) {
        Attribute a = doc.find(e, resId, name);
        String v = doc.stringValue(a);
        if (v == null || a.type() != AxmlDocument.TYPE_STRING || v.startsWith(":")) {
            return;
        }
        if (v.equals(oldPkg) || v.startsWith(oldPkg + ".") || v.startsWith(oldPkg + ":")) {
            String nv = newPkg + v.substring(oldPkg.length());
            doc.setString(a, nv);
            log.add(name + ": " + v + " -> " + nv);
        }
    }

    private static void renameAuthorities(AxmlDocument doc, Element e, String oldPkg,
            String newPkg, Map<String, String> renames, List<String> log,
            Set<Integer> authorityRefs) {
        Attribute a = doc.find(e, ATTR_AUTHORITIES, "authorities");
        String v = doc.stringValue(a);
        if (v == null) {
            if (a != null && a.type() == AxmlDocument.TYPE_REFERENCE) {
                authorityRefs.add(a.data());
            } else if (a != null) {
                log.add("WARNING: provider authority is not a literal string");
            }
            return;
        }
        String[] parts = v.split(";");
        for (int i = 0; i < parts.length; i++) {
            String auth = parts[i];
            String na = renamePrefixed(auth, oldPkg, newPkg);
            renames.put(auth, na);
            parts[i] = na;
            log.add("authority: " + auth + " -> " + na);
        }
        doc.setString(a, String.join(";", parts));
    }

    /**
     * Gives an app-owned name a unique form: the old package is replaced if
     * it appears, otherwise the new package is prepended.
     */
    public static String renamePrefixed(String value, String oldPkg, String newPkg) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?<![A-Za-z0-9_])" + java.util.regex.Pattern.quote(oldPkg)
                        + "(?![A-Za-z0-9_])").matcher(value);
        if (m.find()) {
            return m.replaceAll(java.util.regex.Matcher.quoteReplacement(newPkg));
        }
        return newPkg + "." + value;
    }

    private static void applyRename(AxmlDocument doc, Attribute a,
            Map<String, String> renames) {
        String v = doc.stringValue(a);
        if (v != null && renames.containsKey(v)) {
            doc.setString(a, renames.get(v));
        }
    }

    /** Sets the app label and the labels of launcher activities. */
    private static void relabel(AxmlDocument doc, List<Element> els, int[] parents,
            String label, boolean isBase, List<String> log) {
        Set<Integer> launchers = new HashSet<>();
        for (int i = 0; i < els.size(); i++) {
            Element e = els.get(i);
            if ("category".equals(doc.nameOf(e))
                    && "android.intent.category.LAUNCHER".equals(
                            doc.stringValue(doc.find(e, ATTR_NAME, "name")))) {
                int filter = parents[i];
                if (filter >= 0 && parents[filter] >= 0) {
                    launchers.add(parents[filter]);
                }
            }
        }
        for (int i = 0; i < els.size(); i++) {
            Element e = els.get(i);
            String tag = doc.nameOf(e);
            boolean app = "application".equals(tag);
            if (!app && !launchers.contains(i)) {
                continue;
            }
            Attribute a = doc.find(e, ATTR_LABEL, "label");
            if (a != null) {
                doc.setString(a, label);
            } else if (app && isBase) {
                doc.addAndroidString(e, ATTR_LABEL, "label", label);
            } else {
                continue;
            }
            log.add("label on <" + tag + "> -> " + label);
        }
    }
}
