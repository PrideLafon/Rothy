package dev.rothy.rt;

/**
 * Per-clone spoofing configuration.
 *
 * <p>This source file is only a compile-time placeholder. The cloner never
 * ships it: for every clone it generates a fresh {@code Cfg} class in dex
 * form whose static fields hold that clone's values. A {@code null} String
 * (or a {@code false} flag) means "do not spoof, pass the real value".
 *
 * <p>The fields are deliberately non-final so that javac does not inline
 * them into {@link Spoof}.
 */
public final class Cfg {
    public static String ANDROID_ID;
    public static String DEVICE_NAME;
    public static String MODEL;
    public static String MANUFACTURER;
    public static String BRAND;
    public static String DEVICE;
    public static String PRODUCT;
    public static String FINGERPRINT;
    public static String HARDWARE;
    public static String BOARD;
    public static String SERIAL;
    public static String WIFI_MAC;
    public static String WIFI_SSID;
    public static String WIFI_BSSID;
    public static String BT_MAC;
    public static String BT_NAME;
    public static String AD_ID;
    public static boolean LOCATION;
    public static double LATITUDE;
    public static double LONGITUDE;
    /** Renamed provider authorities, one {@code old=new} per line. */
    public static String AUTHORITIES;

    private Cfg() {
    }
}
