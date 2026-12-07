package dev.rothy.cloner.dex;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * One API access in the app's code that the cloner redirects to the
 * injected {@code dev.rothy.rt.Spoof} runtime.
 */
public final class Hook {
    /** Type descriptor of the runtime class that receives redirected calls. */
    public static final String SPOOF = "Ldev/rothy/rt/Spoof;";

    /** How the original API is accessed. */
    public enum Kind {
        /** {@code invoke-static}. */
        STATIC_CALL,
        /** {@code invoke-virtual}; the receiver becomes the first argument. */
        VIRTUAL_CALL,
        /** {@code sget-object} of a static String field. */
        STATIC_FIELD
    }

    /** Groups of hooks, enabled only when the clone spoofs that data. */
    public enum Group {
        SETTINGS, BUILD, SERIAL, WIFI, BLUETOOTH, LOCATION, AD_ID,
        /** Provider authorities built at runtime. */
        NAMES
    }

    public final Group group;
    public final Kind kind;
    public final String owner;
    public final String name;
    public final List<String> params;
    public final String returnType;
    public final String hookName;

    private Hook(Group group, Kind kind, String owner, String name,
            List<String> params, String returnType, String hookName) {
        this.group = group;
        this.kind = kind;
        this.owner = owner;
        this.name = name;
        this.params = params;
        this.returnType = returnType;
        this.hookName = hookName;
    }

    /** Parameter types of the replacement method in {@code Spoof}. */
    public List<String> hookParams() {
        if (kind != Kind.VIRTUAL_CALL) {
            return params;
        }
        List<String> p = new ArrayList<>();
        // Classes that belong to the app (not Android) are passed as Object
        // because the runtime cannot reference them.
        p.add(owner.startsWith("Landroid/") || owner.startsWith("Ljava/")
                ? owner : "Ljava/lang/Object;");
        p.addAll(params);
        return p;
    }

    /** A key matching how the access appears in bytecode. */
    public String key() {
        return owner + "->" + name + "(" + String.join("", params) + ")" + returnType;
    }

    private static final String STR = "Ljava/lang/String;";
    private static final String CR = "Landroid/content/ContentResolver;";

    /** All hooks the cloner knows about. */
    public static final List<Hook> ALL;

    static {
        List<Hook> h = new ArrayList<>();
        h.add(call(Group.SETTINGS, Kind.STATIC_CALL, "Landroid/provider/Settings$Secure;",
                "getString", STR, "secureGetString", CR, STR));
        h.add(call(Group.SETTINGS, Kind.STATIC_CALL, "Landroid/provider/Settings$Global;",
                "getString", STR, "globalGetString", CR, STR));
        h.add(call(Group.SETTINGS, Kind.STATIC_CALL, "Landroid/provider/Settings$System;",
                "getString", STR, "systemGetString", CR, STR));
        String[][] build = {
            {"MODEL", "buildModel"}, {"MANUFACTURER", "buildManufacturer"},
            {"BRAND", "buildBrand"}, {"DEVICE", "buildDevice"},
            {"PRODUCT", "buildProduct"}, {"FINGERPRINT", "buildFingerprint"},
            {"HARDWARE", "buildHardware"}, {"BOARD", "buildBoard"},
        };
        for (String[] b : build) {
            h.add(field(Group.BUILD, b[0], b[1]));
        }
        h.add(field(Group.SERIAL, "SERIAL", "buildSerial"));
        h.add(call(Group.SERIAL, Kind.STATIC_CALL, "Landroid/os/Build;",
                "getSerial", STR, "buildGetSerial"));
        String wifi = "Landroid/net/wifi/WifiInfo;";
        h.add(call(Group.WIFI, Kind.VIRTUAL_CALL, wifi, "getMacAddress", STR,
                "wifiGetMacAddress"));
        h.add(call(Group.WIFI, Kind.VIRTUAL_CALL, wifi, "getBSSID", STR, "wifiGetBssid"));
        h.add(call(Group.WIFI, Kind.VIRTUAL_CALL, wifi, "getSSID", STR, "wifiGetSsid"));
        h.add(call(Group.WIFI, Kind.VIRTUAL_CALL, "Ljava/net/NetworkInterface;",
                "getHardwareAddress", "[B", "nifGetHardwareAddress"));
        String bt = "Landroid/bluetooth/BluetoothAdapter;";
        h.add(call(Group.BLUETOOTH, Kind.VIRTUAL_CALL, bt, "getAddress", STR,
                "btGetAddress"));
        h.add(call(Group.BLUETOOTH, Kind.VIRTUAL_CALL, bt, "getName", STR, "btGetName"));
        String loc = "Landroid/location/Location;";
        h.add(call(Group.LOCATION, Kind.VIRTUAL_CALL, loc, "getLatitude", "D",
                "locGetLatitude"));
        h.add(call(Group.LOCATION, Kind.VIRTUAL_CALL, loc, "getLongitude", "D",
                "locGetLongitude"));
        h.add(call(Group.AD_ID, Kind.VIRTUAL_CALL,
                "Lcom/google/android/gms/ads/identifier/AdvertisingIdClient$Info;",
                "getId", STR, "adIdGetId"));
        h.add(call(Group.NAMES, Kind.STATIC_CALL, "Landroid/net/Uri;", "parse",
                "Landroid/net/Uri;", "uriParse", STR));
        h.add(call(Group.NAMES, Kind.VIRTUAL_CALL, "Landroid/net/Uri$Builder;", "authority",
                "Landroid/net/Uri$Builder;", "uriBuilderAuthority", STR));
        String cpc = "Landroid/content/ContentProviderClient;";
        h.add(call(Group.NAMES, Kind.VIRTUAL_CALL, CR, "acquireContentProviderClient", cpc,
                "crAcquireClient", STR));
        h.add(call(Group.NAMES, Kind.VIRTUAL_CALL, CR,
                "acquireUnstableContentProviderClient", cpc, "crAcquireUnstableClient", STR));
        h.add(call(Group.NAMES, Kind.VIRTUAL_CALL, "Landroid/content/pm/PackageManager;",
                "resolveContentProvider", "Landroid/content/pm/ProviderInfo;",
                "pmResolveContentProvider", STR, "I"));
        ALL = Collections.unmodifiableList(h);
    }

    private static Hook call(Group g, Kind k, String owner, String name, String ret,
            String hook, String... params) {
        return new Hook(g, k, owner, name, Arrays.asList(params), ret, hook);
    }

    private static Hook field(Group g, String field, String hook) {
        return new Hook(g, Kind.STATIC_FIELD, "Landroid/os/Build;", field,
                Collections.emptyList(), STR, hook);
    }
}
