package dev.rothy.cloner;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import dev.rothy.cloner.axml.AxmlDocument;
import dev.rothy.cloner.axml.ManifestPatcher;
import dev.rothy.cloner.axml.ResourceTable;
import dev.rothy.cloner.sign.ApkSigning;
import dev.rothy.cloner.sign.SigningKey;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end tests on real APKs. Set {@code -Dfixtures=DIR} to a folder of
 * APKs (the build passes it through); without it these tests are skipped.
 */
class ApkClonerTest {
    @TempDir
    Path tmp;

    static List<File> fixtures() {
        String dir = System.getProperty("fixtures", "");
        List<File> out = new ArrayList<>();
        File[] files = dir.isEmpty() ? null : new File(dir).listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.getName().endsWith(".apk")) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    @Test
    void manifestRoundTripIsByteExact() throws Exception {
        assumeTrue(!fixtures().isEmpty(), "no fixtures");
        for (File apk : fixtures()) {
            try (ZipFile zip = new ZipFile(apk)) {
                byte[] m = ApkCloner.readManifest(zip);
                assertArrayEquals(m, AxmlDocument.parse(m).toBytes(), apk.getName());
            }
        }
    }

    @Test
    void resourceTableRoundTripIsByteExact() throws Exception {
        assumeTrue(!fixtures().isEmpty(), "no fixtures");
        int checked = 0;
        for (File apk : fixtures()) {
            try (ZipFile zip = new ZipFile(apk)) {
                ZipEntry e = zip.getEntry("resources.arsc");
                if (e == null) {
                    continue;
                }
                byte[] arsc = ApkCloner.readEntry(zip, e);
                assertArrayEquals(arsc, ResourceTable.parse(arsc).toBytes(), apk.getName());
                checked++;
            }
        }
        assumeTrue(checked > 0, "no fixture has resources.arsc");
    }

    @Test
    void renamingAResourceStringKeepsTheOthers() throws Exception {
        assumeTrue(!fixtures().isEmpty(), "no fixtures");
        for (File apk : fixtures()) {
            try (ZipFile zip = new ZipFile(apk)) {
                ZipEntry e = zip.getEntry("resources.arsc");
                if (e == null) {
                    continue;
                }
                byte[] arsc = ApkCloner.readEntry(zip, e);
                ResourceTable t = ResourceTable.parse(arsc);
                if (t.string(1) == null) {
                    continue;
                }
                String before0 = t.string(0);
                String before1 = t.string(1);
                assertTrue(t.rename(Set.of(1), v -> v + ".renamed-with-a-longer-name"));
                ResourceTable again = ResourceTable.parse(t.toBytes());
                assertEquals(before0, again.string(0));
                assertEquals(before1 + ".renamed-with-a-longer-name", again.string(1));
                return;
            }
        }
    }

    @Test
    void addingAnAttributeNameShiftsReferencesCorrectly() throws Exception {
        assumeTrue(!fixtures().isEmpty(), "no fixtures");
        try (ZipFile zip = new ZipFile(fixtures().get(0))) {
            byte[] m = ApkCloner.readManifest(zip);
            AxmlDocument doc = AxmlDocument.parse(m);
            AxmlDocument.Element app = doc.elements().stream()
                    .filter(e -> "application".equals(doc.nameOf(e))).findFirst().get();
            // android:taskAffinity is unlikely to be in the map already.
            doc.addAndroidString(app, 0x01010012, "taskAffinity", "x.y");
            AxmlDocument again = AxmlDocument.parse(doc.toBytes());
            assertEquals("manifest", again.nameOf(again.elements().get(0)));
            assertEquals(ManifestPatcher.packageName(m),
                    ManifestPatcher.packageName(doc.toBytes()));
            AxmlDocument.Element app2 = again.elements().stream()
                    .filter(e -> "application".equals(again.nameOf(e))).findFirst().get();
            assertEquals("x.y", again.stringValue(again.find(app2, 0x01010012, "taskAffinity")));
        }
    }

    @Test
    void clonesRealApksIntoValidInstallablePackages() throws Exception {
        assumeTrue(!fixtures().isEmpty(), "no fixtures");
        SigningKey key = SigningKey.generate();
        for (File apk : fixtures()) {
            String original = ApkCloner.packageOf(apk);
            ApkCloner.Request req = new ApkCloner.Request();
            req.inputs.add(apk);
            req.outputDir = tmp.resolve(apk.getName()).toFile();
            req.newPackage = ApkCloner.clonePackage(original, 2);
            req.label = "Clone Two";
            req.key = key;
            req.spoof = new SpoofConfig().randomizeIdentity(new Random(42));
            req.spoof.location = true;
            req.spoof.latitude = 48.8584;
            req.spoof.longitude = 2.2945;

            ApkCloner.Result r = new ApkCloner(s -> { }).clone(req);
            assertEquals(1, r.outputs.size());
            File out = r.outputs.get(0);
            assertNull(ApkSigning.verify(out), "signature");
            assertTrue(r.warnings.isEmpty(), r.warnings.toString());

            try (ZipFile zip = new ZipFile(out)) {
                byte[] m = ApkCloner.readManifest(zip);
                assertEquals(req.newPackage, ManifestPatcher.packageName(m));
                assertManifestIsConsistent(m, original, req.newPackage);

                int dexCount = 0;
                boolean hasCfg = false;
                for (ZipEntry e : java.util.Collections.list(zip.entries())) {
                    if (e.getName().matches("classes\\d*\\.dex")) {
                        dexCount++;
                        DexBackedDexFile dex = new DexBackedDexFile(Opcodes.getDefault(),
                                ApkCloner.readEntry(zip, e));
                        hasCfg |= dex.getClasses().stream()
                                .anyMatch(c -> c.getType().equals("Ldev/rothy/rt/Cfg;"));
                    }
                    assertFalse(e.getName().matches("META-INF/(?!CERT\\.)[^/]+\\.(SF|RSA)"),
                            "old signature left: " + e.getName());
                }
                assertTrue(hasCfg, "runtime dex missing");
                assertTrue(dexCount >= 2);

                ZipEntry arsc = zip.getEntry("resources.arsc");
                if (arsc != null) {
                    assertEquals(ZipEntry.STORED, arsc.getMethod(),
                            "resources.arsc must stay uncompressed (Android 11+)");
                    assertEquals(0, dataOffset(out, arsc) % 4, "resources.arsc alignment");
                }
            }
        }
    }

    @Test
    void uncompressedNativeLibrariesStayPageAligned() throws Exception {
        assumeTrue(!fixtures().isEmpty(), "no fixtures");
        // Copy a real APK and add an uncompressed .so, as VPN apps often have.
        File in = tmp.resolve("with-lib.apk").toFile();
        try (ZipFile src = new ZipFile(fixtures().get(0));
                java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(
                        new java.io.FileOutputStream(in))) {
            for (ZipEntry e : java.util.Collections.list(src.entries())) {
                out.putNextEntry(new ZipEntry(e.getName()));
                out.write(ApkCloner.readEntry(src, e));
                out.closeEntry();
            }
            byte[] lib = new byte[70001];
            new Random(1).nextBytes(lib);
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(lib);
            ZipEntry so = new ZipEntry("lib/arm64-v8a/libprobe.so");
            so.setMethod(ZipEntry.STORED);
            so.setSize(lib.length);
            so.setCrc(crc.getValue());
            out.putNextEntry(so);
            out.write(lib);
            out.closeEntry();
        }
        ApkCloner.Request req = new ApkCloner.Request();
        req.inputs.add(in);
        req.outputDir = tmp.resolve("lib-out").toFile();
        req.newPackage = ApkCloner.clonePackage(ApkCloner.packageOf(in), 1);
        req.key = SigningKey.generate();
        File out = new ApkCloner(s -> { }).clone(req).outputs.get(0);
        try (ZipFile zip = new ZipFile(out)) {
            ZipEntry so = zip.getEntry("lib/arm64-v8a/libprobe.so");
            assertEquals(ZipEntry.STORED, so.getMethod(), ".so must stay uncompressed");
            // 16 KB covers both 4 KB and 16 KB page-size devices.
            assertEquals(0, dataOffset(out, so) % 16384, ".so page alignment");
        }
    }

    @Test
    void backupIsTurnedOffSoARemadeCloneStartsEmpty() throws Exception {
        assumeTrue(!fixtures().isEmpty(), "no fixtures");
        for (File apk : fixtures()) {
            try (ZipFile zip = new ZipFile(apk)) {
                byte[] m = ApkCloner.readManifest(zip);
                String pkg = ManifestPatcher.packageName(m) + ".clone9";
                AxmlDocument doc = AxmlDocument.parse(
                        ManifestPatcher.patch(m, pkg, null, true, false, true).manifest);
                AxmlDocument.Element app = doc.elements().stream()
                        .filter(e -> "application".equals(doc.nameOf(e))).findFirst().get();
                int[] ids = {0x01010280, 0x0101059a};
                String[] names = {"allowBackup", "hasFragileUserData"};
                for (int i = 0; i < ids.length; i++) {
                    int id = ids[i];
                    AxmlDocument.Attribute a = doc.find(app, id, names[i]);
                    assertNotNull(a, apk.getName() + " attr " + Integer.toHexString(id));
                    assertEquals(AxmlDocument.TYPE_INT_BOOLEAN, a.type());
                    assertEquals(0, a.data());
                }
                // Parses as a whole and keeps the package.
                assertEquals(pkg, ManifestPatcher.packageName(doc.toBytes()));
            }
        }
    }

    @Test
    void crashCatcherIsRegisteredInTheManifest() throws Exception {
        assumeTrue(!fixtures().isEmpty(), "no fixtures");
        for (File apk : fixtures()) {
            try (ZipFile zip = new ZipFile(apk)) {
                byte[] m = ApkCloner.readManifest(zip);
                String pkg = ManifestPatcher.packageName(m) + ".clone9";
                byte[] out = ManifestPatcher.patch(m, pkg, "X", true, true).manifest;
                AxmlDocument doc = AxmlDocument.parse(out);
                int[] parents = doc.parents();
                List<AxmlDocument.Element> els = doc.elements();
                boolean provider = false;
                boolean query = false;
                for (int i = 0; i < els.size(); i++) {
                    AxmlDocument.Element e = els.get(i);
                    String name = doc.stringValue(doc.find(e, 0x01010003, "name"));
                    if ("provider".equals(doc.nameOf(e))
                            && ManifestPatcher.CRASH_CATCHER.equals(name)) {
                        provider = true;
                        assertEquals("application", doc.nameOf(els.get(parents[i])));
                        assertEquals(pkg + ".rothy.crashcatcher",
                                doc.stringValue(doc.find(e, 0x01010018, "authorities")));
                        AxmlDocument.Attribute exported = doc.find(e, 0x01010010, "exported");
                        assertEquals(AxmlDocument.TYPE_INT_BOOLEAN, exported.type());
                        assertEquals(0, exported.data());
                    }
                    if ("package".equals(doc.nameOf(e)) && "dev.rothy.app".equals(name)) {
                        query = true;
                        assertEquals("queries", doc.nameOf(els.get(parents[i])));
                    }
                }
                assertTrue(provider, "crash catcher provider missing in " + apk.getName());
                assertTrue(query, "<queries> for Rothy missing in " + apk.getName());
                // Must still be a valid document that round-trips exactly.
                assertArrayEquals(out, AxmlDocument.parse(out).toBytes());
            }
        }
    }

    @Test
    void identityPersistsAcrossSaveAndLoad() {
        SpoofConfig a = new SpoofConfig().randomizeIdentity(new Random(7));
        a.location = true;
        a.latitude = 1.5;
        Properties p = a.toProperties();
        SpoofConfig b = SpoofConfig.fromProperties(p);
        assertEquals(p, b.toProperties());
        assertEquals(a.groups(), b.groups());
        assertTrue(a.androidId.matches("[0-9a-f]{16}"));
        assertTrue(a.wifiMac.matches("[0-9a-f][26ae](:[0-9a-f]{2}){5}"), a.wifiMac);
    }

    @Test
    void renameRespectsPackageBoundaries() {
        assertEquals("com.app.clone1.provider",
                invokeRename("com.app.provider", "com.app", "com.app.clone1"));
        assertEquals("com.app.clone1.com.apple.files",
                invokeRename("com.apple.files", "com.app", "com.app.clone1"));
    }

    private static String invokeRename(String v, String o, String n) {
        try {
            java.lang.reflect.Method m = ManifestPatcher.class
                    .getDeclaredMethod("renamePrefixed", String.class, String.class, String.class);
            m.setAccessible(true);
            return (String) m.invoke(null, v, o, n);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** Checks that nothing app-owned still uses the original package. */
    private static void assertManifestIsConsistent(byte[] m, String oldPkg, String newPkg) {
        AxmlDocument doc = AxmlDocument.parse(m);
        for (AxmlDocument.Element e : doc.elements()) {
            String tag = doc.nameOf(e);
            if (tag.equals("provider")) {
                String auth = doc.stringValue(doc.find(e, 0x01010018, "authorities"));
                if (auth != null) {
                    for (String a : auth.split(";")) {
                        assertTrue(a.startsWith(newPkg), "authority " + a);
                    }
                }
            }
            if (tag.equals("permission")) {
                String name = doc.stringValue(doc.find(e, 0x01010003, "name"));
                assertTrue(name.startsWith(newPkg), "permission " + name);
            }
            if (tag.equals("activity") || tag.equals("service") || tag.equals("receiver")) {
                String name = doc.stringValue(doc.find(e, 0x01010003, "name"));
                assertNotNull(name);
                assertFalse(name.startsWith("."), "relative class " + name);
                assertFalse(name.startsWith(newPkg + "."),
                        "class names must keep the original package: " + name);
            }
        }
    }

    /** Offset of an entry's data, read from its local file header. */
    private static long dataOffset(File zipFile, ZipEntry entry) throws Exception {
        try (RandomAccessFile raf = new RandomAccessFile(zipFile, "r")) {
            byte[] all = new byte[(int) raf.length()];
            raf.readFully(all);
            byte[] name = entry.getName().getBytes("UTF-8");
            for (int i = 0; i + 30 + name.length < all.length; i++) {
                if (all[i] == 'P' && all[i + 1] == 'K' && all[i + 2] == 3 && all[i + 3] == 4) {
                    int nameLen = (all[i + 26] & 0xff) | ((all[i + 27] & 0xff) << 8);
                    int extraLen = (all[i + 28] & 0xff) | ((all[i + 29] & 0xff) << 8);
                    if (nameLen == name.length && java.util.Arrays.equals(name, 0, nameLen,
                            all, i + 30, i + 30 + nameLen)) {
                        return i + 30L + nameLen + extraLen;
                    }
                }
            }
        }
        throw new AssertionError("entry not found");
    }
}
