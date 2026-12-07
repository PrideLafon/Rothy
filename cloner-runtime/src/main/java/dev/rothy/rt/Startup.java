package dev.rothy.rt;

import android.app.Activity;
import android.app.Application;
import android.app.LocaleManager;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.util.Log;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Applies a clone's language and time zone. Runs from {@link CrashCatcher}'s
 * {@code onCreate}, before any of the app's own code.
 */
final class Startup {
    private static final String TAG = "Rothy";

    private Startup() {
    }

    static void apply(Context ctx) {
        if (Cfg.TIME_ZONE != null) {
            TimeZone.setDefault(TimeZone.getTimeZone(Cfg.TIME_ZONE));
        }
        if (Cfg.LANGUAGE == null) {
            return;
        }
        Locale loc = Locale.forLanguageTag(Cfg.LANGUAGE);
        Locale.setDefault(loc);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                // Android keeps a per-app language; setting it changes every
                // screen of the app, exactly like the system's own setting.
                LocaleManager lm = ctx.getSystemService(LocaleManager.class);
                LocaleList want = new LocaleList(loc);
                if (lm != null && !want.equals(lm.getApplicationLocales())) {
                    lm.setApplicationLocales(want);
                }
                return;
            }
            setLocale(ctx.getResources(), loc);
            Context app = ctx.getApplicationContext();
            if (app instanceof Application) {
                ((Application) app).registerActivityLifecycleCallbacks(new Callbacks(loc));
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "Could not set the clone's language: " + e);
        }
    }

    static void setLocale(Resources res, Locale loc) {
        Configuration c = new Configuration(res.getConfiguration());
        c.setLocale(loc);
        res.updateConfiguration(c, res.getDisplayMetrics());
    }

    /** Before Android 13: switch each activity's resources as it is created. */
    static final class Callbacks implements Application.ActivityLifecycleCallbacks {
        private final Locale loc;

        Callbacks(Locale loc) {
            this.loc = loc;
        }

        @Override
        public void onActivityCreated(Activity a, Bundle state) {
            // Called from super.onCreate(), before the app inflates its views.
            setLocale(a.getResources(), loc);
        }

        @Override
        public void onActivityStarted(Activity a) {
        }

        @Override
        public void onActivityResumed(Activity a) {
        }

        @Override
        public void onActivityPaused(Activity a) {
        }

        @Override
        public void onActivityStopped(Activity a) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity a, Bundle state) {
        }

        @Override
        public void onActivityDestroyed(Activity a) {
        }
    }
}
