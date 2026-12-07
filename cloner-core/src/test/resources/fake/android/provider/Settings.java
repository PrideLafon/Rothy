package android.provider;

import android.content.ContentResolver;

/** Test double returning "real-<name>" for every setting. */
public final class Settings {
    public static final class Secure {
        public static String getString(ContentResolver cr, String name) {
            return "real-secure-" + name;
        }
    }

    public static final class Global {
        public static String getString(ContentResolver cr, String name) {
            return "real-global-" + name;
        }
    }

    public static final class System {
        public static String getString(ContentResolver cr, String name) {
            return "real-system-" + name;
        }
    }
}
