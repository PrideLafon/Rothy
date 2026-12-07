package dev.rothy.probe;

import android.app.Activity;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.widget.TextView;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Logs one line, {@code ROTHY_PROBE {json}}, describing what this app sees.
 * Start it with {@code --ez crash true} to make it crash on purpose.
 */
public class ProbeActivity extends Activity {
    private static final String TAG = "ROTHY_PROBE";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        JSONObject r = new JSONObject();
        try {
            r.put("pkg", getPackageName());
            r.put("androidId", Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ANDROID_ID));
            r.put("model", Build.MODEL);
            r.put("manufacturer", Build.MANUFACTURER);
            r.put("fingerprint", Build.FINGERPRINT);

            Location l = new Location("gps");
            l.setLatitude(1.5);
            l.setLongitude(2.5);
            r.put("lat", l.getLatitude());
            r.put("lng", l.getLongitude());

            // Hard-coded authority: the cloner must rewrite this string.
            r.put("providerStatic", owner("content://dev.rothy.probe.data/ping"));
            // Authority built at runtime from the package name.
            r.put("providerDynamic", owner("content://" + getPackageName() + ".data/ping"));
            // Built at runtime from the class's package, which the clone keeps:
            // only the runtime translation can fix this one.
            r.put("providerRuntime", owner("content://"
                    + ProbeActivity.class.getPackage().getName() + ".data/ping"));
            // Authority from a string resource, shared with the manifest.
            r.put("providerResource",
                    owner("content://" + getString(R.string.res_authority) + "/ping"));

            // Echoed back so the test never matches a report from an earlier launch.
            r.put("nonce", getIntent().getStringExtra("nonce"));
            r.put("language", Locale.getDefault().toLanguageTag());
            r.put("resLanguage",
                    getResources().getConfiguration().getLocales().get(0).toLanguageTag());
            r.put("timeZone", TimeZone.getDefault().getID());

            SharedPreferences prefs = getSharedPreferences("probe", MODE_PRIVATE);
            int launches = prefs.getInt("launches", 0) + 1;
            prefs.edit().putInt("launches", launches).commit();
            r.put("launches", launches);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        Log.i(TAG, r.toString());
        TextView tv = new TextView(this);
        tv.setText(r.toString().replace(",", ",\n"));
        tv.setPadding(32, 32, 32, 32);
        setContentView(tv);

        if (getIntent().getBooleanExtra("crash", false)) {
            throw new IllegalStateException("Rothy probe test crash");
        }
    }

    private String owner(String uri) {
        try (Cursor c = getContentResolver().query(Uri.parse(uri), null, null, null, null)) {
            if (c == null || !c.moveToFirst()) {
                return "error: no result";
            }
            return c.getString(0);
        } catch (RuntimeException e) {
            return "error: " + e.getClass().getSimpleName();
        }
    }
}
