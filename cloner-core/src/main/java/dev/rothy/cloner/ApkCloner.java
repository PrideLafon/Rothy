package dev.rothy.cloner;

import dev.rothy.cloner.axml.AxmlDocument;
import dev.rothy.cloner.axml.ManifestPatcher;
import dev.rothy.cloner.axml.ResourceTable;
import dev.rothy.cloner.dex.DexPatcher;
import dev.rothy.cloner.dex.Hook;
import dev.rothy.cloner.dex.RuntimeDex;
import dev.rothy.cloner.sign.ApkSigning;
import dev.rothy.cloner.sign.SigningKey;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Turns an installed app's APK (plus any split APKs) into an independent
 * clone with its own package name, data, signing key and device identity.
 */
public final class ApkCloner {
    private static final Pattern DEX = Pattern.compile("classes(\\d*)\\.dex");
    private static final Pattern SIGNATURE_FILE = Pattern.compile(
            "META-INF/([^/]+\\.(SF|RSA|DSA|EC)|MANIFEST\\.MF)", Pattern.CASE_INSENSITIVE);

    /** What to clone and how. */
    public static final class Request {
        /** Base APK and split APKs, in any order. */
        public final List<File> inputs = new ArrayList<>();
        /** Directory for the signed clone APKs. */
        public File outputDir;
        /** The clone's package name. */
        public String newPackage;
        /** New launcher label, or null to keep the original. */
        public String label;
        /** Identity to report; empty means no spoofing. */
        public SpoofConfig spoof = new SpoofConfig();
        /** Signing key. */
        public SigningKey key;
        /** Inject the crash catcher, which reports crashes to the Rothy app. */
        public boolean crashReporter = true;
        /**
         * Translate provider names the app builds while it runs. Off for a
         * "safe" clone, which keeps code changes to the minimum.
         */
        public boolean translateNames = true;
        /**
         * Turn off Android backup for the clone. Otherwise a clone that is
         * uninstalled and made again under the same name gets the old
         * clone's data, logins included, restored from backup.
         */
        public boolean noBackup = true;
        /**
         * Background color for the clone's adaptive icon as 0xAARRGGBB, so
         * clones look different on the home screen; null keeps the icon.
         */
        public Integer iconColor;
        /** Dex files patched in parallel; 0 means one per CPU core. */
        public int threads;
    }

    /** What a clone run produced. */
    public static final class Result {
        public String oldPackage;
        public String newPackage;
        public final List<File> outputs = new ArrayList<>();
        public final List<String> manifestLog = new ArrayList<>();
        public final Map<String, Integer> codeChanges = new TreeMap<>();
        public final List<String> warnings = new ArrayList<>();
    }

    private final Consumer<String> progress;
    private final Set<Integer> authorityResources = new HashSet<>();
    /** Every provider authority the clone renamed, old to new. */
    private final Map<String, String> authorities = new LinkedHashMap<>();

    /**
     * Creates a cloner.
     *
     * @param progress receives short progress messages
     */
    public ApkCloner(Consumer<String> progress) {
        this.progress = progress;
    }

    /**
     * Derives a clone package name: {@code com.app} becomes
     * {@code com.app.clone3}.
     *
     * @param original the original package name
     * @param number clone number
     * @return the clone package name
     */
    public static String clonePackage(String original, int number) {
        return original + ".clone" + number;
    }

    /**
     * Reads the package name of an APK.
     *
     * @param apk the APK
     * @return its package name
     * @throws IOException if the APK cannot be read
     */
    public static String packageOf(File apk) throws IOException {
        try (ZipFile zip = new ZipFile(apk)) {
            return ManifestPatcher.packageName(readManifest(zip));
        }
    }

    /**
     * Finds the original package name among base/split APKs and bundles.
     *
     * @param inputs the input files
     * @param workDir where bundles may be unpacked
     * @return the base APK's package name
     * @throws IOException if an input cannot be read
     */
    public static String basePackage(List<File> inputs, File workDir) throws IOException {
        for (File f : expandBundles(inputs, workDir)) {
            try (ZipFile zip = new ZipFile(f)) {
                byte[] m = readManifest(zip);
                if (ManifestPatcher.splitName(m) == null) {
                    return ManifestPatcher.packageName(m);
                }
            }
        }
        throw new IllegalArgumentException("No base APK among the inputs");
    }

    /**
     * Runs the clone.
     *
     * @param req the request
     * @return the result
     * @throws IOException if reading, patching or signing fails
     */
    public Result clone(Request req) throws IOException {
        if (req.inputs.isEmpty()) {
            throw new IllegalArgumentException("No input APKs");
        }
        List<File> apks = expandBundles(req.inputs, req.outputDir);
        File base = null;
        List<File> splits = new ArrayList<>();
        for (File f : apks) {
            String split;
            try (ZipFile zip = new ZipFile(f)) {
                split = ManifestPatcher.splitName(readManifest(zip));
            }
            if (split == null) {
                if (base != null) {
                    throw new IllegalArgumentException("Two base APKs given: "
                            + base.getName() + " and " + f.getName());
                }
                base = f;
            } else {
                splits.add(f);
            }
        }
        if (base == null) {
            throw new IllegalArgumentException("No base APK among the inputs");
        }
        Files.createDirectories(req.outputDir.toPath());

        Result result = new Result();
        result.newPackage = req.newPackage;
        Map<String, String> renames = new LinkedHashMap<>();
        authorityResources.clear();
        authorities.clear();
        result.oldPackage = packageOf(base);
        // Authorities and permissions are renamed in the base manifest; the
        // splits and all code then use the same rename table.
        cloneOne(base, true, req, renames, result);
        for (File split : splits) {
            cloneOne(split, false, req, renames, result);
        }
        return result;
    }

    private void cloneOne(File apk, boolean isBase, Request req,
            Map<String, String> renames, Result result) throws IOException {
        progress.accept("Patching " + apk.getName());
        String outName = isBase ? req.newPackage + ".apk"
                : req.newPackage + "-" + apk.getName();
        File unsigned = new File(req.outputDir, outName + ".unsigned");
        File signed = new File(req.outputDir, outName);
        try (ZipFile zip = new ZipFile(apk)) {
            ManifestPatcher.Result mr = ManifestPatcher.patch(readManifest(zip),
                    req.newPackage, req.label, isBase,
                    req.crashReporter || req.spoof.needsStartup(), req.noBackup);
            renames.putAll(mr.renames);
            authorityResources.addAll(mr.authorityResources);
            authorities.putAll(mr.authorities);
            if (isBase) {
                result.manifestLog.addAll(mr.log);
            }
            Map<String, byte[]> replaced = new TreeMap<>();
            replaced.put("AndroidManifest.xml", mr.manifest);
            patchResourceAuthorities(zip, result.oldPackage, req.newPackage, renames,
                    replaced, result);
            if (isBase && req.iconColor != null) {
                recolorIcon(zip, mr.iconResources, req.iconColor, replaced, result);
            }
            patchDexes(zip, req, renames, replaced, result);
            if (isBase && needsRuntime(req)) {
                int next = nextDexIndex(zip);
                Map<String, Object> cfg = cfgValues(req.spoof);
                cfg.put("CRASH_REPORTS", req.crashReporter);
                cfg.put("AUTHORITIES", hookGroups(req).contains(Hook.Group.NAMES)
                        ? authorityTable() : null);
                replaced.put("classes" + next + ".dex", RuntimeDex.build(cfg));
                result.manifestLog.add("added Rothy runtime as classes" + next + ".dex");
            }
            writeZip(zip, replaced, unsigned);
        }
        progress.accept("Signing " + signed.getName());
        ApkSigning.sign(unsigned, signed, req.key);
        Files.delete(unsigned.toPath());
        String err = ApkSigning.verify(signed);
        if (err != null) {
            throw new IOException("Signature verification failed: " + err);
        }
        result.outputs.add(signed);
    }

    /**
     * Renames provider authorities that the manifest takes from string
     * resources, in the resource table itself so code that reads the same
     * resource agrees with the manifest.
     */
    private void patchResourceAuthorities(ZipFile zip, String oldPkg, String newPkg,
            Map<String, String> renames, Map<String, byte[]> replaced, Result result)
            throws IOException {
        ZipEntry e = zip.getEntry("resources.arsc");
        if (authorityResources.isEmpty() || e == null) {
            return;
        }
        ResourceTable table = ResourceTable.parse(readEntry(zip, e));
        Set<Integer> indexes = table.stringIndexes(authorityResources);
        Map<String, String> changed = new LinkedHashMap<>();
        boolean any = table.rename(indexes, v -> {
            String[] parts = v.split(";");
            for (int i = 0; i < parts.length; i++) {
                String nv = ManifestPatcher.renamePrefixed(parts[i], oldPkg, newPkg);
                changed.put(parts[i], nv);
                parts[i] = nv;
            }
            return String.join(";", parts);
        });
        if (any) {
            replaced.put("resources.arsc", table.toBytes());
            renames.putAll(changed);
            authorities.putAll(changed);
            changed.forEach((k, v) -> result.manifestLog.add(
                    "authority (resource): " + k + " -> " + v));
        }
    }

    /** A distinct icon background color for clone number {@code n}. */
    public static int iconColorFor(int n) {
        int[] palette = {
            0xFF1E88E5, 0xFFFB8C00, 0xFF43A047, 0xFF8E24AA, 0xFFE53935,
            0xFF00897B, 0xFFD81B60, 0xFF5E35B1, 0xFF6D4C41, 0xFF546E7A,
        };
        return palette[Math.floorMod(n - 1, palette.length)];
    }

    /**
     * Sets the background layer of the app's adaptive icon to a plain color.
     * Legacy bitmap icons are left alone.
     */
    private void recolorIcon(ZipFile zip, Set<Integer> icons, int argb,
            Map<String, byte[]> replaced, Result result) throws IOException {
        ZipEntry arsc = zip.getEntry("resources.arsc");
        if (icons.isEmpty() || arsc == null) {
            return;
        }
        ResourceTable table = ResourceTable.parse(
                replaced.containsKey("resources.arsc") ? replaced.get("resources.arsc")
                        : readEntry(zip, arsc));
        int changed = 0;
        for (int index : table.stringIndexes(icons)) {
            String path = table.string(index);
            ZipEntry e = path == null || !path.endsWith(".xml") ? null : zip.getEntry(path);
            if (e == null || replaced.containsKey(path)) {
                continue;
            }
            AxmlDocument doc;
            try {
                doc = AxmlDocument.parse(readEntry(zip, e));
            } catch (RuntimeException ex) {
                continue;
            }
            List<AxmlDocument.Element> els = doc.elements();
            if (els.isEmpty() || !"adaptive-icon".equals(doc.nameOf(els.get(0)))) {
                continue;
            }
            for (AxmlDocument.Element el : els) {
                if ("background".equals(doc.nameOf(el))) {
                    AxmlDocument.Attribute a = doc.find(el, ATTR_DRAWABLE, "drawable");
                    if (a != null) {
                        doc.setColor(a, argb);
                        replaced.put(path, doc.toBytes());
                        changed++;
                    }
                }
            }
        }
        result.manifestLog.add(changed > 0
                ? String.format("icon: background set to #%06X", argb & 0xFFFFFF)
                : "icon: not an adaptive icon, left as it is");
    }

    private static final int ATTR_DRAWABLE = 0x01010199;

    private void patchDexes(ZipFile zip, Request req, Map<String, String> renames,
            Map<String, byte[]> replaced, Result result) throws IOException {
        List<ZipEntry> dexes = new ArrayList<>();
        for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
            ZipEntry entry = e.nextElement();
            if (DEX.matcher(entry.getName()).matches()) {
                dexes.add(entry);
            }
        }
        if (dexes.isEmpty() || (hookGroups(req).isEmpty() && renames.isEmpty())) {
            return;
        }
        int cpus = req.threads > 0 ? req.threads
                : Runtime.getRuntime().availableProcessors();
        int threads = Math.max(1, Math.min(dexes.size(), cpus));
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<DexJob>> jobs = new ArrayList<>();
            for (ZipEntry entry : dexes) {
                byte[] in = readEntry(zip, entry);
                jobs.add(pool.submit(() -> {
                    DexJob job = new DexJob();
                    job.patcher = new DexPatcher(hookGroups(req), renames);
                    try {
                        byte[] out = job.patcher.patch(in);
                        job.output = out == in ? null : out;
                    } catch (RuntimeException ex) {
                        // dexlib2 cannot read some obfuscated dex files; keep
                        // them as they are rather than fail the whole clone.
                        job.error = entry.getName() + " left unpatched: " + ex;
                    }
                    return job;
                }));
            }
            for (int i = 0; i < jobs.size(); i++) {
                DexJob job = jobs.get(i).get();
                if (job.error != null) {
                    result.warnings.add(job.error);
                }
                job.patcher.stats.forEach((k, v) -> result.codeChanges.merge(k, v, Integer::sum));
                if (job.output != null) {
                    replaced.put(dexes.get(i).getName(), job.output);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        } catch (ExecutionException e) {
            throw new IOException("Dex patching failed: " + e.getCause(), e.getCause());
        } finally {
            pool.shutdownNow();
        }
    }

    private static final class DexJob {
        DexPatcher patcher;
        byte[] output;
        String error;
    }

    private static int nextDexIndex(ZipFile zip) {
        int max = 0;
        for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
            java.util.regex.Matcher m = DEX.matcher(e.nextElement().getName());
            if (m.matches()) {
                max = Math.max(max, m.group(1).isEmpty() ? 1 : Integer.parseInt(m.group(1)));
            }
        }
        return max + 1;
    }

    /** Maps the config to the runtime's Cfg constants (all fields present). */
    private Set<Hook.Group> hookGroups(Request req) {
        Set<Hook.Group> g = EnumSet.noneOf(Hook.Group.class);
        g.addAll(req.spoof.groups());
        if (req.translateNames && !authorities.isEmpty()) {
            g.add(Hook.Group.NAMES);
        }
        return g;
    }

    private boolean needsRuntime(Request req) {
        return req.crashReporter || !hookGroups(req).isEmpty() || req.spoof.needsStartup();
    }

    private String authorityTable() {
        StringBuilder sb = new StringBuilder();
        authorities.forEach((k, v) -> {
            if (!k.equals(v)) {
                sb.append(k).append('=').append(v).append('\n');
            }
        });
        return sb.toString();
    }

    static Map<String, Object> cfgValues(SpoofConfig c) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (Field f : SpoofConfig.fields()) {
            try {
                m.put(SpoofConfig.constantName(f.getName()), f.get(c));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        m.put("CRASH_REPORTS", Boolean.FALSE);
        m.put("AUTHORITIES", null);
        return m;
    }

    /**
     * Copies every entry except old signature files, swapping in replaced
     * entries. Entries keep their compression method, so uncompressed
     * resources and native libraries stay uncompressed.
     */
    private static void writeZip(ZipFile zip, Map<String, byte[]> replaced, File out)
            throws IOException {
        Set<String> written = new HashSet<>();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
            for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                ZipEntry entry = e.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || SIGNATURE_FILE.matcher(name).matches()
                        || name.equals("stamp-cert-sha256") || !written.add(name)) {
                    continue;
                }
                byte[] data = replaced.containsKey(name) ? replaced.get(name)
                        : readEntry(zip, entry);
                // Keep the original method: Android 11+ rejects a compressed
                // resources.arsc, and stored dex/.so files must stay stored.
                boolean store = entry.getMethod() == ZipEntry.STORED;
                putEntry(zos, name, data, store);
            }
            for (Map.Entry<String, byte[]> r : replaced.entrySet()) {
                if (written.add(r.getKey())) {
                    putEntry(zos, r.getKey(), r.getValue(), false);
                }
            }
        }
    }

    private static void putEntry(ZipOutputStream zos, String name, byte[] data,
            boolean store) throws IOException {
        ZipEntry ne = new ZipEntry(name);
        ne.setTime(1262304000000L); // 2010-01-01, like Android build tools
        if (store) {
            CRC32 crc = new CRC32();
            crc.update(data);
            ne.setMethod(ZipEntry.STORED);
            ne.setSize(data.length);
            ne.setCompressedSize(data.length);
            ne.setCrc(crc.getValue());
        } else {
            ne.setMethod(ZipEntry.DEFLATED);
        }
        zos.putNextEntry(ne);
        zos.write(data);
        zos.closeEntry();
    }

    static byte[] readManifest(ZipFile zip) throws IOException {
        ZipEntry e = zip.getEntry("AndroidManifest.xml");
        if (e == null) {
            throw new IOException(zip.getName() + " has no AndroidManifest.xml");
        }
        return readEntry(zip, e);
    }

    static byte[] readEntry(ZipFile zip, ZipEntry e) throws IOException {
        try (InputStream in = zip.getInputStream(e)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(
                    (int) Math.max(32, Math.min(e.getSize(), Integer.MAX_VALUE - 8)));
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    /**
     * Expands {@code .apks}/{@code .xapk} bundles (zips of APKs) into their
     * APKs; plain APKs are returned as they are.
     */
    static List<File> expandBundles(List<File> inputs, File workDir) throws IOException {
        List<File> out = new ArrayList<>();
        for (File f : inputs) {
            String n = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (!(n.endsWith(".apks") || n.endsWith(".xapk"))) {
                out.add(f);
                continue;
            }
            File dir = new File(workDir, ".bundle-" + f.getName());
            Files.createDirectories(dir.toPath());
            try (ZipFile zip = new ZipFile(f)) {
                for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                    ZipEntry entry = e.nextElement();
                    String name = entry.getName();
                    if (entry.isDirectory() || !name.toLowerCase(java.util.Locale.ROOT)
                            .endsWith(".apk")) {
                        continue;
                    }
                    File dest = new File(dir, new File(name).getName());
                    try (InputStream in = zip.getInputStream(entry);
                            OutputStream os = new FileOutputStream(dest)) {
                        byte[] buf = new byte[65536];
                        for (int r; (r = in.read(buf)) > 0; ) {
                            os.write(buf, 0, r);
                        }
                    }
                    out.add(dest);
                }
            }
        }
        return out;
    }
}
