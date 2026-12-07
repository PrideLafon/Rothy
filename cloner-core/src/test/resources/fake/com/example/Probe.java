package com.example;

import android.bluetooth.BluetoothAdapter;
import android.content.ContentResolver;
import android.location.Location;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.os.Build;
import android.provider.Settings;
import com.google.android.gms.ads.identifier.AdvertisingIdClient;

/**
 * Stand-in for app code: reads identifiers the way real apps do. It is
 * compiled, dexed, patched by the cloner, converted back and executed.
 */
public class Probe {
    public static String androidId() {
        return Settings.Secure.getString(new ContentResolver(), "android_id");
    }

    public static String otherSetting() {
        return Settings.Secure.getString(new ContentResolver(), "screen_brightness");
    }

    public static String deviceName() {
        return Settings.Global.getString(new ContentResolver(), "device_name");
    }

    /** Field reads mixed with branches and a loop, to exercise relocation. */
    public static String buildInfo() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2; i++) {
            if (i == 0) {
                sb.append(Build.MANUFACTURER).append('/');
            } else {
                sb.append(Build.MODEL);
            }
        }
        return sb + "|" + Build.FINGERPRINT + "|" + Build.SERIAL + "|" + Build.getSerial();
    }

    public static String wifi(WifiInfo info) {
        return info.getMacAddress() + "|" + info.getSSID() + "|" + info.getBSSID();
    }

    public static String bluetooth(BluetoothAdapter a) {
        return a.getAddress() + "|" + a.getName();
    }

    public static String location(Location l) {
        return l.getLatitude() + "," + l.getLongitude();
    }

    public static String adId(AdvertisingIdClient.Info info) {
        return info.getId();
    }

    /** Model read inside a try block, which must keep working. */
    public static String guarded() {
        try {
            return Build.MODEL.toUpperCase();
        } catch (RuntimeException e) {
            return "failed";
        }
    }

    public static String providerUri() {
        return "content://com.example.files/docs/1";
    }

    public static String authority() {
        return "com.example.files";
    }

    /** Authority assembled at runtime, which no build-time rename can see. */
    public static String runtimeUri(String pkg) {
        return Uri.parse("content://" + pkg + ".files/docs/2").toString();
    }

    public static String builtUri(String pkg) {
        return new Uri.Builder().authority(pkg + ".files").build().toString();
    }

    /** Another app's provider: must be left alone. */
    public static String otherAppUri(String pkg) {
        return Uri.parse("content://" + pkg + ".other/x").toString();
    }
}
