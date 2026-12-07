package dev.rothy.cloner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.OutputMode;
import com.googlecode.d2j.dex.Dex2jar;
import dev.rothy.cloner.dex.DexPatcher;
import dev.rothy.cloner.dex.Hook;
import dev.rothy.cloner.dex.RuntimeDex;
import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs patched app code for real: a probe "app" is compiled, converted to
 * dex, patched by {@link DexPatcher}, converted back to JVM bytecode and
 * executed against Android test doubles together with the spoof runtime.
 */
class SpoofRuntimeTest {
    @TempDir
    static Path tmp;

    private static Path fakeClasses;
    private static byte[] probeDex;

    @BeforeAll
    static void compileProbe() throws Exception {
        Path src = Paths.get("src/test/resources/fake");
        List<String> files;
        try (Stream<Path> s = Files.walk(src)) {
            files = s.filter(p -> p.toString().endsWith(".java"))
                    .map(Path::toString).collect(Collectors.toList());
        }
        fakeClasses = tmp.resolve("fake-classes");
        Files.createDirectories(fakeClasses);
        List<String> args = new ArrayList<>(List.of("--release", "8", "-Xlint:-options",
                "-d", fakeClasses.toString()));
        args.addAll(files);
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        assertEquals(0, javac.run(null, null, null, args.toArray(new String[0])));

        Path dexDir = tmp.resolve("probe-dex");
        Files.createDirectories(dexDir);
        D8.run(D8Command.builder()
                .addProgramFiles(fakeClasses.resolve("com/example/Probe.class"))
                .setMinApiLevel(21)
                .setOutput(dexDir, OutputMode.DexIndexed)
                .build());
        probeDex = Files.readAllBytes(dexDir.resolve("classes.dex"));
    }

    /** Converts dex files to a jar and loads the probe through it. */
    private static Class<?> load(String name, byte[]... dexes) throws Exception {
        List<URL> urls = new ArrayList<>();
        for (int i = 0; i < dexes.length; i++) {
            Path jar = tmp.resolve(name + i + ".jar");
            Dex2jar.from(dexes[i]).to(jar);
            urls.add(jar.toUri().toURL());
        }
        // Android test doubles last, so the probe comes from the dex.
        urls.add(fakeClasses.toUri().toURL());
        URLClassLoader cl = new URLClassLoader(urls.toArray(new URL[0]), null);
        return cl.loadClass("com.example.Probe");
    }

    private static Object call(Class<?> probe, String method, Object... args)
            throws Exception {
        for (Method m : probe.getMethods()) {
            if (m.getName().equals(method)) {
                Object[] real = new Object[m.getParameterCount()];
                for (int i = 0; i < real.length; i++) {
                    real[i] = args.length > i ? args[i]
                            : probe.getClassLoader().loadClass(m.getParameterTypes()[i].getName())
                                    .getConstructor().newInstance();
                }
                return m.invoke(null, real);
            }
        }
        throw new NoSuchMethodException(method);
    }

    private static SpoofConfig fullConfig() {
        SpoofConfig c = new SpoofConfig();
        c.androidId = "0123456789abcdef";
        c.deviceName = "Clone Phone";
        c.applyPreset(DevicePreset.byId("pixel8"));
        c.serial = "SPOOFSERIAL";
        c.wifiMac = "02:00:00:00:00:01";
        c.wifiSsid = "CloneNet";
        c.wifiBssid = "02:00:00:00:00:02";
        c.btMac = "02:00:00:00:00:03";
        c.btName = "Clone BT";
        c.adId = "00000000-0000-4000-8000-000000000000";
        c.location = true;
        c.latitude = 48.8584;
        c.longitude = 2.2945;
        return c;
    }

    @Test
    void unpatchedProbeSeesRealValues() throws Exception {
        Class<?> p = load("orig", probeDex);
        assertEquals("real-secure-android_id", call(p, "androidId"));
        assertEquals("RealMaker/RealModel|real/fingerprint|REALSERIAL|REALSERIAL2",
                call(p, "buildInfo"));
        assertEquals("51.5,-0.12", call(p, "location"));
    }

    @Test
    void patchedProbeSeesSpoofedValues() throws Exception {
        SpoofConfig cfg = fullConfig();
        DexPatcher patcher = new DexPatcher(cfg.groups(),
                Map.of("com.example.files", "com.example.clone1.files"));
        byte[] patched = patcher.patch(probeDex);
        byte[] runtime = RuntimeDex.build(ApkCloner.cfgValues(cfg));
        String dump = System.getProperty("dumpDex", "");
        if (!dump.isEmpty()) { // lets external tools (dexdump) inspect the output
            Files.write(Paths.get(dump, "probe-original.dex"), probeDex);
            Files.write(Paths.get(dump, "probe-patched.dex"), patched);
            Files.write(Paths.get(dump, "runtime.dex"), runtime);
        }
        Class<?> p = load("patched", patched, runtime);

        assertEquals("0123456789abcdef", call(p, "androidId"));
        assertEquals("real-secure-screen_brightness", call(p, "otherSetting"),
                "settings that are not spoofed must pass through");
        assertEquals("Clone Phone", call(p, "deviceName"));
        assertEquals("Google/Pixel 8|" + cfg.fingerprint + "|SPOOFSERIAL|SPOOFSERIAL",
                call(p, "buildInfo"));
        assertEquals("02:00:00:00:00:01|\"CloneNet\"|02:00:00:00:00:02", call(p, "wifi"));
        assertEquals("02:00:00:00:00:03|Clone BT", call(p, "bluetooth"));
        assertEquals("48.8584,2.2945", call(p, "location"));
        assertEquals(cfg.adId, call(p, "adId"));
        assertEquals("PIXEL 8", call(p, "guarded"));
        assertEquals("content://com.example.clone1.files/docs/1", call(p, "providerUri"));
        assertEquals("com.example.clone1.files", call(p, "authority"));
        assertTrue(patcher.stats.get("Build.MODEL") >= 2, patcher.stats.toString());
    }

    @Test
    void runtimeBuiltAuthoritiesAreTranslated() throws Exception {
        Map<String, String> renames = Map.of("com.example.files", "com.example.clone1.files");
        DexPatcher patcher = new DexPatcher(EnumSet.of(Hook.Group.NAMES), renames);
        Map<String, Object> cfg = ApkCloner.cfgValues(new SpoofConfig());
        cfg.put("AUTHORITIES", "com.example.files=com.example.clone1.files\n");
        Class<?> p = load("names", patcher.patch(probeDex), RuntimeDex.build(cfg));
        assertEquals("content://com.example.clone1.files/docs/2",
                call(p, "runtimeUri", "com.example"));
        assertEquals("content://com.example.clone1.files", call(p, "builtUri", "com.example"));
        assertEquals("content://com.example.other/x", call(p, "otherAppUri", "com.example"));
        assertEquals("content://com.example.clone1.files/docs/1", call(p, "providerUri"));
    }

    @Test
    void onlyEnabledGroupsAreHooked() throws Exception {
        SpoofConfig cfg = new SpoofConfig();
        cfg.androidId = "fedcba9876543210";
        DexPatcher patcher = new DexPatcher(cfg.groups(), Map.of());
        byte[] patched = patcher.patch(probeDex);
        Class<?> p = load("partial", patched,
                RuntimeDex.build(ApkCloner.cfgValues(cfg)));
        assertEquals("fedcba9876543210", call(p, "androidId"));
        assertEquals("51.5,-0.12", call(p, "location"));
        assertEquals("RealMaker/RealModel|real/fingerprint|REALSERIAL|REALSERIAL2",
                call(p, "buildInfo"));
    }

    @Test
    void noConfigLeavesDexUntouched() throws Exception {
        DexPatcher patcher = new DexPatcher(EnumSet.noneOf(Hook.Group.class), Map.of());
        assertTrue(patcher.patch(probeDex) == probeDex);
    }

    @Test
    void runtimeProvidesEveryHook() throws Exception {
        List<String> methods = RuntimeDex.runtimeMethods();
        for (Hook h : Hook.ALL) {
            String sig = Hook.SPOOF + "->" + h.hookName + "("
                    + String.join("", h.hookParams()) + ")" + h.returnType;
            assertTrue(methods.contains(sig), "runtime lacks " + sig);
        }
        assertTrue(methods.stream().anyMatch(m -> m.startsWith("Ldev/rothy/rt/CrashCatcher;->onCreate")),
                "crash catcher missing from the runtime");
        // Cfg must define every field the runtime reads.
        Map<String, Object> values = ApkCloner.cfgValues(new SpoofConfig());
        File runtimeSrc = new File("../cloner-runtime/src/main/java/dev/rothy/rt/Cfg.java");
        for (String line : Files.readAllLines(runtimeSrc.toPath())) {
            line = line.trim();
            if (line.startsWith("public static ")) {
                String field = line.replaceAll(".* (\\w+);$", "$1");
                assertTrue(values.containsKey(field), "Cfg." + field + " not generated");
            }
        }
    }
}
