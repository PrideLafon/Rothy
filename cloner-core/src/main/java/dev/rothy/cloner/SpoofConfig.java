package dev.rothy.cloner;

import dev.rothy.cloner.dex.Hook;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.security.SecureRandom;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * What a clone reports about the device. A {@code null} value means "show
 * the real value". Field names match {@code dev.rothy.rt.Cfg} in the
 * injected runtime, which is generated from this object.
 */
public final class SpoofConfig {
    public String androidId;
    public String deviceName;
    public String model;
    public String manufacturer;
    public String brand;
    public String device;
    public String product;
    public String fingerprint;
    public String hardware;
    public String board;
    public String serial;
    public String wifiMac;
    public String wifiSsid;
    public String wifiBssid;
    public String btMac;
    public String btName;
    public String adId;
    /** Language tag, e.g. {@code fr-FR}; null keeps the phone's language. */
    public String language;
    /** Time zone ID, e.g. {@code Europe/Paris}; null keeps the phone's. */
    public String timeZone;
    public boolean location;
    public double latitude;
    public double longitude;

    /** True if nothing is spoofed. */
    public boolean isEmpty() {
        return groups().isEmpty() && !needsStartup();
    }

    /** True if the clone sets its language or time zone at startup. */
    public boolean needsStartup() {
        return language != null || timeZone != null;
    }

    /**
     * Checks a language tag such as {@code fr} or {@code pt-BR}.
     *
     * @return the tag in canonical form
     */
    public static String checkLanguage(String tag) {
        String t = Locale.forLanguageTag(tag.trim().replace('_', '-')).toLanguageTag();
        if (t.equals("und") || !t.matches("[a-z]{2,3}(-[A-Za-z0-9]{2,8})*")) {
            throw new IllegalArgumentException("not a language tag: " + tag
                    + " (try fr, en-GB or pt-BR)");
        }
        return t;
    }

    /** Checks a time zone ID such as {@code Europe/Paris}. */
    public static String checkTimeZone(String id) {
        String z = id.trim();
        if (!java.util.Arrays.asList(java.util.TimeZone.getAvailableIDs()).contains(z)) {
            throw new IllegalArgumentException("unknown time zone: " + id
                    + " (try Europe/Paris or America/New_York)");
        }
        return z;
    }

    /** Hook groups needed for the values that are set. */
    public Set<Hook.Group> groups() {
        Set<Hook.Group> g = EnumSet.noneOf(Hook.Group.class);
        if (androidId != null || deviceName != null || btName != null || btMac != null) {
            g.add(Hook.Group.SETTINGS);
        }
        if (model != null || manufacturer != null || brand != null || device != null
                || product != null || fingerprint != null || hardware != null
                || board != null) {
            g.add(Hook.Group.BUILD);
        }
        if (serial != null) {
            g.add(Hook.Group.SERIAL);
        }
        if (wifiMac != null || wifiSsid != null || wifiBssid != null) {
            g.add(Hook.Group.WIFI);
        }
        if (btMac != null || btName != null) {
            g.add(Hook.Group.BLUETOOTH);
        }
        if (location) {
            g.add(Hook.Group.LOCATION);
        }
        if (adId != null) {
            g.add(Hook.Group.AD_ID);
        }
        return g;
    }

    /** Applies a device profile (model, brand, fingerprint, ...). */
    public SpoofConfig applyPreset(DevicePreset p) {
        manufacturer = p.manufacturer;
        brand = p.brand;
        model = p.model;
        device = p.device;
        product = p.product;
        hardware = p.hardware;
        board = p.board;
        fingerprint = p.fingerprint;
        if (deviceName == null) {
            deviceName = p.marketingName;
        }
        if (btName == null) {
            btName = p.marketingName;
        }
        return this;
    }

    /**
     * Fills every unset identifier with a fresh random value, giving the
     * clone its own identity. Location and Wi-Fi network names are left
     * alone because there is no sensible random value for them.
     *
     * @param rnd source of randomness
     * @return this
     */
    public SpoofConfig randomizeIdentity(Random rnd) {
        if (androidId == null) {
            androidId = hex(rnd, 8);
        }
        if (serial == null) {
            serial = alnum(rnd, 12);
        }
        if (wifiMac == null) {
            wifiMac = randomMac(rnd);
        }
        if (btMac == null) {
            btMac = randomMac(rnd);
        }
        if (adId == null) {
            // A version-4 (random) UUID, the format Google's ad ID uses.
            long hi = (rnd.nextLong() & ~0xf000L) | 0x4000L;
            long lo = (rnd.nextLong() & 0x3fffffffffffffffL) | 0x8000000000000000L;
            adId = new UUID(hi, lo).toString();
        }
        if (model == null) {
            applyPreset(DevicePreset.ALL.get(rnd.nextInt(DevicePreset.ALL.size())));
        }
        return this;
    }

    /** Randomizes using a secure random source. */
    public SpoofConfig randomizeIdentity() {
        return randomizeIdentity(new SecureRandom());
    }

    // ---- persistence ----------------------------------------------------------

    /** Saves all set values, so a re-clone keeps the same identity. */
    public Properties toProperties() {
        Properties p = new Properties();
        for (Field f : fields()) {
            if (!location && (f.getType() == double.class || f.getType() == boolean.class)) {
                continue; // location values only mean something when enabled
            }
            try {
                Object v = f.get(this);
                if (v != null) {
                    p.setProperty(f.getName(), String.valueOf(v));
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        return p;
    }

    /** Loads values saved by {@link #toProperties()}. */
    public static SpoofConfig fromProperties(Properties p) {
        SpoofConfig c = new SpoofConfig();
        for (Field f : fields()) {
            String v = p.getProperty(f.getName());
            if (v == null) {
                continue;
            }
            try {
                if (f.getType() == String.class) {
                    f.set(c, v);
                } else if (f.getType() == boolean.class) {
                    f.setBoolean(c, Boolean.parseBoolean(v));
                } else if (f.getType() == double.class) {
                    f.setDouble(c, Double.parseDouble(v));
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        return c;
    }

    /** Copies every set value of {@code other} over this one. */
    public SpoofConfig overlay(SpoofConfig other) {
        for (Field f : fields()) {
            try {
                Object v = f.get(other);
                if (f.getType() == boolean.class) {
                    if ((Boolean) v) {
                        f.set(this, v);
                    }
                } else if (f.getType() == double.class) {
                    if (other.location) {
                        f.set(this, v);
                    }
                } else if (v != null) {
                    f.set(this, v);
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        return this;
    }

    static Field[] fields() {
        return java.util.Arrays.stream(SpoofConfig.class.getDeclaredFields())
                .filter(f -> !Modifier.isStatic(f.getModifiers()))
                .toArray(Field[]::new);
    }

    /** Converts a camelCase field name to the runtime's CONSTANT name. */
    static String constantName(String field) {
        switch (field) {
            case "wifiMac": return "WIFI_MAC";
            case "wifiSsid": return "WIFI_SSID";
            case "wifiBssid": return "WIFI_BSSID";
            case "btMac": return "BT_MAC";
            case "btName": return "BT_NAME";
            case "adId": return "AD_ID";
            default:
                return field.replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT);
        }
    }

    // ---- random helpers --------------------------------------------------------

    static String hex(Random rnd, int bytes) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bytes; i++) {
            sb.append(String.format("%02x", rnd.nextInt(256)));
        }
        return sb.toString();
    }

    static String alnum(Random rnd, int len) {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ0123456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) {
            sb.append(chars.charAt(rnd.nextInt(chars.length())));
        }
        return sb.toString();
    }

    /** A locally administered, unicast MAC address. */
    static String randomMac(Random rnd) {
        byte[] b = new byte[6];
        rnd.nextBytes(b);
        b[0] = (byte) ((b[0] & 0xfc) | 0x02);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            if (i > 0) {
                sb.append(':');
            }
            sb.append(String.format("%02x", b[i] & 0xff));
        }
        return sb.toString();
    }
}
