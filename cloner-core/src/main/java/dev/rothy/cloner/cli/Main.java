package dev.rothy.cloner.cli;

import dev.rothy.cloner.ApkCloner;
import dev.rothy.cloner.DevicePreset;
import dev.rothy.cloner.SpoofConfig;
import dev.rothy.cloner.axml.ManifestPatcher;
import dev.rothy.cloner.sign.SigningKey;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.zip.ZipFile;

/** Command-line entry point: {@code rothy clone|info|presets}. */
public final class Main {
    private static final PrintStream OUT = System.out;

    private Main() {
    }

    /**
     * Runs the CLI.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (IllegalArgumentException e) {
            System.err.println("error: " + e.getMessage());
            System.exit(2);
        } catch (IOException e) {
            System.err.println("error: " + e.getMessage());
            System.exit(1);
        }
    }

    static int run(String[] args) throws IOException {
        if (args.length == 0 || args[0].equals("-h") || args[0].equals("--help")) {
            OUT.print(USAGE);
            return 0;
        }
        switch (args[0]) {
            case "clone":
                return cloneCommand(Options.parse(args, 1));
            case "info":
                return infoCommand(args);
            case "presets":
                for (DevicePreset p : DevicePreset.ALL) {
                    OUT.printf("%-16s %s (%s %s)%n", p.id, p.marketingName,
                            p.manufacturer, p.model);
                }
                return 0;
            default:
                throw new IllegalArgumentException("unknown command '" + args[0]
                        + "' (try --help)");
        }
    }

    private static int infoCommand(String[] args) throws IOException {
        if (args.length < 2) {
            throw new IllegalArgumentException("info needs an APK");
        }
        File apk = new File(args[1]);
        String pkg = ApkCloner.packageOf(apk);
        OUT.println("package: " + pkg);
        try (ZipFile zip = new ZipFile(apk)) {
            java.util.zip.ZipEntry me = zip.getEntry("AndroidManifest.xml");
            if (me == null) {
                throw new IllegalArgumentException(apk + " has no AndroidManifest.xml");
            }
            byte[] m = zip.getInputStream(me).readAllBytes();
            String split = ManifestPatcher.splitName(m);
            OUT.println("type:    " + (split == null ? "base APK" : "split '" + split + "'"));
            long dexCount = zip.stream().filter(e -> e.getName().matches("classes\\d*\\.dex"))
                    .count();
            OUT.println("dex:     " + dexCount + " file(s)");
            ManifestPatcher.Result r = ManifestPatcher.patch(m, pkg + ".clone1", null,
                    split == null);
            OUT.println("A clone would change:");
            for (String line : r.log) {
                OUT.println("  " + line);
            }
        }
        return 0;
    }

    private static int cloneCommand(Options o) throws IOException {
        if (o.inputs.isEmpty()) {
            throw new IllegalArgumentException("clone needs at least one APK");
        }
        if (o.count > 1 && o.packageName != null) {
            throw new IllegalArgumentException("--package cannot be used with --count");
        }
        File keystore = o.keystore != null ? o.keystore
                : new File(System.getProperty("user.home"), ".rothy/clones.p12");
        boolean newKey = !keystore.isFile();
        SigningKey key = SigningKey.loadOrCreate(keystore, o.keystorePass.toCharArray());
        if (newKey) {
            OUT.println("Created signing key " + keystore
                    + " (back it up: updates to clones need it)");
        }

        List<File> inputs = new ArrayList<>();
        for (String s : o.inputs) {
            File f = new File(s);
            if (!f.isFile()) {
                throw new IllegalArgumentException("no such file: " + s);
            }
            inputs.add(f);
        }

        ApkCloner cloner = new ApkCloner(msg -> OUT.println("  " + msg));
        SecureRandom rnd = new SecureRandom();
        for (int i = 0; i < o.count; i++) {
            int number = o.number + i;
            ApkCloner.Request req = new ApkCloner.Request();
            req.inputs.addAll(inputs);
            req.outputDir = o.outDir;
            req.key = key;
            req.crashReporter = o.crashReporter;
            String original = ApkCloner.basePackage(inputs, o.outDir);
            req.newPackage = o.packageName != null ? o.packageName
                    : ApkCloner.clonePackage(original, number);
            if (o.label != null) {
                req.label = o.count > 1 ? o.label + " " + number : o.label;
            }
            // A safe clone only renames the package: no spoofing, no runtime
            // name translation. It tells cloning problems from spoofing ones.
            req.spoof = o.safe ? new SpoofConfig() : identityFor(o, req.newPackage, rnd);
            req.translateNames = !o.safe;
            req.noBackup = !o.allowBackup;
            req.iconColor = "none".equals(o.iconColor) ? null
                    : "auto".equals(o.iconColor) ? ApkCloner.iconColorFor(number)
                    : (int) (0xFF000000L | Long.parseLong(o.iconColor.substring(1), 16));

            OUT.println("Clone #" + number + " -> " + req.newPackage);
            ApkCloner.Result r = cloner.clone(req);
            report(r, req);
        }
        return 0;
    }

    /** Loads the clone's saved identity, applies options, and saves it. */
    private static SpoofConfig identityFor(Options o, String pkg, SecureRandom rnd)
            throws IOException {
        File file = new File(o.outDir, pkg + ".identity.properties");
        SpoofConfig cfg = new SpoofConfig();
        if (file.isFile() && !o.resetIdentity) {
            Properties p = new Properties();
            try (InputStream in = new FileInputStream(file)) {
                p.load(in);
            }
            cfg = SpoofConfig.fromProperties(p);
        }
        cfg.overlay(o.spoof);
        if (o.preset != null) {
            cfg.applyPreset(DevicePreset.byId(o.preset));
        }
        if (o.randomIdentity) {
            cfg.randomizeIdentity(rnd);
        }
        if (!cfg.isEmpty()) {
            o.outDir.mkdirs();
            try (OutputStream out = new FileOutputStream(file)) {
                cfg.toProperties().store(out, "Identity of clone " + pkg
                        + " - reused on re-clone so the app sees the same device");
            }
        } else if (file.isFile()) {
            // --reset-identity with no new values: really forget the old one,
            // so a later clone does not bring it back.
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        return cfg;
    }

    private static void report(ApkCloner.Result r, ApkCloner.Request req) {
        for (String line : r.manifestLog) {
            OUT.println("  manifest: " + line);
        }
        for (Map.Entry<String, Integer> e : r.codeChanges.entrySet()) {
            OUT.println("  code:     " + e.getKey() + " x" + e.getValue());
        }
        Properties p = req.spoof.toProperties();
        for (String k : new java.util.TreeSet<>(p.stringPropertyNames())) {
            OUT.println("  spoof:    " + k + " = " + p.getProperty(k));
        }
        for (String w : r.warnings) {
            OUT.println("  WARNING:  " + w);
        }
        OUT.println("  Output:");
        StringBuilder install = new StringBuilder(r.outputs.size() > 1
                ? "adb install-multiple" : "adb install");
        for (File f : r.outputs) {
            OUT.println("    " + f.getPath());
            install.append(' ').append(f.getPath());
        }
        OUT.println("  Install: " + install);
        OUT.println();
    }

    /** Parsed clone options. */
    static final class Options {
        final List<String> inputs = new ArrayList<>();
        File outDir = new File("clones");
        int number = 1;
        int count = 1;
        String packageName;
        String label;
        File keystore;
        String keystorePass = "rothy";
        boolean randomIdentity;
        boolean resetIdentity;
        boolean crashReporter = true;
        boolean safe;
        boolean allowBackup;
        String iconColor = "auto";
        String preset;
        final SpoofConfig spoof = new SpoofConfig();

        static Options parse(String[] args, int from) {
            Options o = new Options();
            SecureRandom rnd = new SecureRandom();
            for (int i = from; i < args.length; i++) {
                String a = args[i];
                if (!a.startsWith("-")) {
                    o.inputs.add(a);
                    continue;
                }
                switch (a) {
                    case "--random-identity": o.randomIdentity = true; continue;
                    case "--reset-identity": o.resetIdentity = true; continue;
                    case "--no-crash-reporter": o.crashReporter = false; continue;
                    case "--safe": o.safe = true; continue;
                    case "--allow-backup": o.allowBackup = true; continue;
                    default: break;
                }
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException(a + " needs a value");
                }
                String v = args[++i];
                SpoofConfig s = o.spoof;
                switch (a) {
                    case "-o": case "--out": o.outDir = new File(v); break;
                    case "-n": case "--number": o.number = positive(a, v); break;
                    case "-c": case "--count": o.count = positive(a, v); break;
                    case "-p": case "--package": o.packageName = checkPackage(v); break;
                    case "-l": case "--label": o.label = v; break;
                    case "--keystore": o.keystore = new File(v); break;
                    case "--keystore-pass": o.keystorePass = v; break;
                    case "--device": DevicePreset.byId(v); o.preset = v; break;
                    case "--android-id":
                        s.androidId = "random".equals(v) ? Identity.androidId(rnd)
                                : Identity.checkHex(v);
                        break;
                    case "--serial":
                        s.serial = "random".equals(v) ? Identity.serial(rnd) : v;
                        break;
                    case "--wifi-mac":
                        s.wifiMac = "random".equals(v) ? Identity.mac(rnd) : Identity.checkMac(v);
                        break;
                    case "--bt-mac":
                        s.btMac = "random".equals(v) ? Identity.mac(rnd) : Identity.checkMac(v);
                        break;
                    case "--ad-id":
                        s.adId = "random".equals(v) ? java.util.UUID.randomUUID().toString() : v;
                        break;
                    case "--wifi-ssid": s.wifiSsid = v; break;
                    case "--wifi-bssid": s.wifiBssid = Identity.checkMac(v); break;
                    case "--bt-name": s.btName = v; break;
                    case "--device-name": s.deviceName = v; break;
                    case "--icon-color":
                        if (!v.matches("auto|none|#[0-9A-Fa-f]{6}")) {
                            throw new IllegalArgumentException("--icon-color takes auto, none or #RRGGBB");
                        }
                        o.iconColor = v;
                        break;
                    case "--language": s.language = SpoofConfig.checkLanguage(v); break;
                    case "--time-zone": s.timeZone = SpoofConfig.checkTimeZone(v); break;
                    case "--model": s.model = v; break;
                    case "--manufacturer": s.manufacturer = v; break;
                    case "--brand": s.brand = v; break;
                    case "--fingerprint": s.fingerprint = v; break;
                    case "--location": {
                        String[] ll = v.split(",");
                        if (ll.length != 2) {
                            throw new IllegalArgumentException("--location needs LAT,LNG");
                        }
                        s.location = true;
                        s.latitude = Double.parseDouble(ll[0].trim());
                        s.longitude = Double.parseDouble(ll[1].trim());
                        if (Math.abs(s.latitude) > 90 || Math.abs(s.longitude) > 180) {
                            throw new IllegalArgumentException("--location out of range");
                        }
                        break;
                    }
                    default:
                        throw new IllegalArgumentException("unknown option " + a);
                }
            }
            if (o.safe && (o.randomIdentity || o.preset != null || !o.spoof.isEmpty())) {
                throw new IllegalArgumentException("--safe cannot be combined with identity options");
            }
            return o;
        }

        private static int positive(String opt, String v) {
            int n = Integer.parseInt(v);
            if (n < 1) {
                throw new IllegalArgumentException(opt + " must be >= 1");
            }
            return n;
        }

        private static String checkPackage(String v) {
            if (!v.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) {
                throw new IllegalArgumentException("invalid package name: " + v);
            }
            return v;
        }
    }

    /** Random identifier helpers for explicit "random" option values. */
    static final class Identity {
        static String androidId(SecureRandom rnd) {
            return new SpoofConfig().randomizeIdentity(rnd).androidId;
        }

        static String serial(SecureRandom rnd) {
            return new SpoofConfig().randomizeIdentity(rnd).serial;
        }

        static String mac(SecureRandom rnd) {
            return new SpoofConfig().randomizeIdentity(rnd).wifiMac;
        }

        static String checkHex(String v) {
            if (!v.matches("[0-9a-fA-F]{16}")) {
                throw new IllegalArgumentException("Android ID must be 16 hex digits");
            }
            return v.toLowerCase(java.util.Locale.ROOT);
        }

        static String checkMac(String v) {
            if (!v.matches("([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}")) {
                throw new IllegalArgumentException("MAC must look like 02:11:22:33:44:55");
            }
            return v.toLowerCase(java.util.Locale.ROOT);
        }
    }

    private static final String USAGE = String.join("\n",
            "Rothy - run several independent copies of an Android app",
            "",
            "Usage:",
            "  rothy clone <base.apk> [split.apk...] [options]",
            "  rothy clone <app.apks|app.xapk> [options]",
            "  rothy info <app.apk>",
            "  rothy presets",
            "",
            "Clone options:",
            "  -o, --out DIR          output folder (default: clones)",
            "  -n, --number N         clone number, used in the package name (default 1)",
            "  -c, --count K          make K clones numbered N, N+1, ...",
            "  -p, --package NAME     explicit package name (single clone only)",
            "  -l, --label TEXT       launcher name (number appended with --count)",
            "  --keystore FILE        signing keystore (default ~/.rothy/clones.p12)",
            "  --keystore-pass PASS   keystore password (default: rothy)",
            "  --allow-backup         keep the app's Android backup setting (by default",
            "                         it is off, so a re-made clone starts empty)",
            "  --no-crash-reporter    don't send the clone's crashes to the Rothy app",
            "",
            "Identity (each clone remembers its identity in OUT/<pkg>.identity.properties):",
            "  --random-identity      fill everything not given with random values",
            "                         (Android ID, serial, MACs, ad ID, device model)",
            "  --reset-identity       ignore the saved identity",
            "  --language TAG         app language, e.g. fr, en-GB, pt-BR",
            "  --time-zone ID         time zone, e.g. Europe/Paris",
            "  --icon-color C         auto (a colour per clone number), none or #RRGGBB",
            "  --safe                 fewest changes: no spoofing, no runtime renaming",
            "                         (use it to check whether spoofing breaks an app)",
            "  --android-id HEX|random",
            "  --device PRESET        device model profile (see: presets)",
            "  --model / --manufacturer / --brand / --fingerprint TEXT",
            "  --serial TEXT|random",
            "  --wifi-mac MAC|random  --wifi-ssid NAME  --wifi-bssid MAC",
            "  --bt-mac MAC|random    --bt-name NAME    --device-name NAME",
            "  --ad-id UUID|random    advertising ID",
            "  --location LAT,LNG     fixed GPS location",
            "",
            "Example: three WhatsApp clones, each its own phone:",
            "  rothy clone base.apk split_*.apk -c 3 -l \"WA\" --random-identity",
            "");
}
