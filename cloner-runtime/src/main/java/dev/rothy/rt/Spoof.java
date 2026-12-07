package dev.rothy.rt;

import android.bluetooth.BluetoothAdapter;
import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.location.Location;
import android.net.wifi.WifiInfo;
import android.os.Build;
import android.provider.Settings;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.HashMap;
import java.util.Map;

/**
 * Replacement targets for the call sites the cloner rewrites.
 *
 * <p>Every method here has the same parameters as the API call it replaces,
 * with the receiver (for instance calls) moved to the first parameter. When
 * the clone's {@link Cfg} has no value for an identifier, the real API is
 * called, so behaviour is unchanged.
 */
public final class Spoof {
    private Spoof() {
    }

    // ---- Provider names ---------------------------------------------------
    //
    // The cloner renames the app's provider authorities everywhere it can see
    // them. Names the app assembles while it runs ("com.app" + ".provider")
    // are caught here instead. Only authorities the clone actually renamed
    // are translated, so other apps' providers stay reachable.

    private static Map<String, String> authorities;

    static String authority(String a) {
        if (a == null || Cfg.AUTHORITIES == null) {
            return a;
        }
        Map<String, String> m = authorities;
        if (m == null) {
            m = new HashMap<>();
            for (String line : Cfg.AUTHORITIES.split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    m.put(line.substring(0, eq), line.substring(eq + 1));
                }
            }
            authorities = m;
        }
        String r = m.get(a);
        return r != null ? r : a;
    }

    /** Rewrites the authority of a {@code content://} URI string. */
    static String contentUri(String s) {
        if (s == null || Cfg.AUTHORITIES == null || !s.startsWith("content://")) {
            return s;
        }
        int end = s.length();
        for (int i = 10; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        String a = s.substring(10, end);
        String n = authority(a);
        return n.equals(a) ? s : "content://" + n + s.substring(end);
    }

    /** Replaces {@code Uri.parse}. */
    public static Uri uriParse(String s) {
        return Uri.parse(contentUri(s));
    }

    /** Replaces {@code Uri.Builder.authority}. */
    public static Uri.Builder uriBuilderAuthority(Uri.Builder b, String a) {
        return b.authority(authority(a));
    }

    /** Replaces {@code ContentResolver.acquireContentProviderClient(String)}. */
    public static ContentProviderClient crAcquireClient(ContentResolver cr, String name) {
        return cr.acquireContentProviderClient(authority(name));
    }

    /** Replaces {@code ContentResolver.acquireUnstableContentProviderClient(String)}. */
    public static ContentProviderClient crAcquireUnstableClient(ContentResolver cr,
            String name) {
        return cr.acquireUnstableContentProviderClient(authority(name));
    }

    /** Replaces {@code PackageManager.resolveContentProvider}. */
    public static ProviderInfo pmResolveContentProvider(PackageManager pm, String name,
            int flags) {
        return pm.resolveContentProvider(authority(name), flags);
    }

    // ---- Settings ---------------------------------------------------------

    /** Replaces {@code Settings.Secure.getString}. */
    public static String secureGetString(ContentResolver cr, String name) {
        String v = settingOverride(name);
        return v != null ? v : Settings.Secure.getString(cr, name);
    }

    /** Replaces {@code Settings.Global.getString}. */
    public static String globalGetString(ContentResolver cr, String name) {
        String v = settingOverride(name);
        return v != null ? v : Settings.Global.getString(cr, name);
    }

    /** Replaces {@code Settings.System.getString}. */
    public static String systemGetString(ContentResolver cr, String name) {
        String v = settingOverride(name);
        return v != null ? v : Settings.System.getString(cr, name);
    }

    private static String settingOverride(String name) {
        if (name == null) {
            return null;
        }
        switch (name) {
            case "android_id":
                return Cfg.ANDROID_ID;
            case "device_name":
                return Cfg.DEVICE_NAME;
            case "bluetooth_name":
                return Cfg.BT_NAME;
            case "bluetooth_address":
                return Cfg.BT_MAC;
            default:
                return null;
        }
    }

    // ---- android.os.Build ---------------------------------------------------

    public static String buildModel() {
        return pick(Cfg.MODEL, Build.MODEL);
    }

    public static String buildManufacturer() {
        return pick(Cfg.MANUFACTURER, Build.MANUFACTURER);
    }

    public static String buildBrand() {
        return pick(Cfg.BRAND, Build.BRAND);
    }

    public static String buildDevice() {
        return pick(Cfg.DEVICE, Build.DEVICE);
    }

    public static String buildProduct() {
        return pick(Cfg.PRODUCT, Build.PRODUCT);
    }

    public static String buildFingerprint() {
        return pick(Cfg.FINGERPRINT, Build.FINGERPRINT);
    }

    public static String buildHardware() {
        return pick(Cfg.HARDWARE, Build.HARDWARE);
    }

    public static String buildBoard() {
        return pick(Cfg.BOARD, Build.BOARD);
    }

    public static String buildSerial() {
        return pick(Cfg.SERIAL, Build.SERIAL);
    }

    /** Replaces {@code Build.getSerial()}. */
    public static String buildGetSerial() {
        return Cfg.SERIAL != null ? Cfg.SERIAL : Build.getSerial();
    }

    // ---- Network hardware ---------------------------------------------------

    /** Replaces {@code WifiInfo.getMacAddress()}. */
    public static String wifiGetMacAddress(WifiInfo info) {
        return Cfg.WIFI_MAC != null ? Cfg.WIFI_MAC : info.getMacAddress();
    }

    /** Replaces {@code WifiInfo.getBSSID()}. */
    public static String wifiGetBssid(WifiInfo info) {
        return Cfg.WIFI_BSSID != null ? Cfg.WIFI_BSSID : info.getBSSID();
    }

    /** Replaces {@code WifiInfo.getSSID()} (Android quotes SSIDs). */
    public static String wifiGetSsid(WifiInfo info) {
        return Cfg.WIFI_SSID != null
                ? "\"" + Cfg.WIFI_SSID + "\"" : info.getSSID();
    }

    /** Replaces {@code NetworkInterface.getHardwareAddress()} for wlan*. */
    public static byte[] nifGetHardwareAddress(NetworkInterface nif)
            throws SocketException {
        if (Cfg.WIFI_MAC != null && nif != null
                && nif.getName() != null && nif.getName().startsWith("wlan")) {
            return macBytes(Cfg.WIFI_MAC);
        }
        return nif.getHardwareAddress();
    }

    /** Replaces {@code BluetoothAdapter.getAddress()}. */
    public static String btGetAddress(BluetoothAdapter adapter) {
        return Cfg.BT_MAC != null ? Cfg.BT_MAC : adapter.getAddress();
    }

    /** Replaces {@code BluetoothAdapter.getName()}. */
    public static String btGetName(BluetoothAdapter adapter) {
        return Cfg.BT_NAME != null ? Cfg.BT_NAME : adapter.getName();
    }

    // ---- Location -----------------------------------------------------------

    /** Replaces {@code Location.getLatitude()}. */
    public static double locGetLatitude(Location loc) {
        return Cfg.LOCATION ? Cfg.LATITUDE : loc.getLatitude();
    }

    /** Replaces {@code Location.getLongitude()}. */
    public static double locGetLongitude(Location loc) {
        return Cfg.LOCATION ? Cfg.LONGITUDE : loc.getLongitude();
    }

    // ---- Advertising ID -----------------------------------------------------

    /**
     * Replaces {@code AdvertisingIdClient.Info.getId()} from Google Play
     * services. The parameter is typed {@code Object} because that class is
     * part of the cloned app, not of Android.
     */
    public static String adIdGetId(Object info) {
        if (Cfg.AD_ID != null) {
            return Cfg.AD_ID;
        }
        try {
            return (String) info.getClass().getMethod("getId").invoke(info);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    // ---- helpers ------------------------------------------------------------

    private static String pick(String spoofed, String real) {
        return spoofed != null ? spoofed : real;
    }

    static byte[] macBytes(String mac) {
        String[] parts = mac.split(":");
        byte[] out = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = (byte) Integer.parseInt(parts[i], 16);
        }
        return out;
    }
}
