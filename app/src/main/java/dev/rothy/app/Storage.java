package dev.rothy.app;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;

/** Where Rothy keeps its signing key and clone identities. */
final class Storage {
    /** Password of the on-device keystore (the file never leaves the app). */
    static final char[] KEY_PASSWORD = "rothy".toCharArray();

    private Storage() {
    }

    static File keystore(Context ctx) {
        return new File(ctx.getFilesDir(), "clones.p12");
    }

    static File identities(Context ctx) {
        return new File(ctx.getFilesDir(), "identities");
    }

    /** Saved settings of one clone: its identity plus "safe" and "label". */
    static File cloneFile(Context ctx, String pkg) {
        return new File(identities(ctx), pkg + ".properties");
    }

    /** Which apps the user picked, for the suggestions on the main screen. */
    static File usageFile(Context ctx) {
        return new File(ctx.getFilesDir(), "usage.properties");
    }

    /** Loads the pick history; empty if there is none. */
    static Properties loadUsage(Context ctx) {
        Properties p = new Properties();
        File f = usageFile(ctx);
        if (f.isFile()) {
            try (InputStream in = new FileInputStream(f)) {
                p.load(in);
            } catch (IOException e) {
                p.clear();
            }
        }
        return p;
    }

    /** Counts one more pick of this app, with the time of the pick. */
    static void recordPick(Context ctx, String pkg) {
        Properties p = loadUsage(ctx);
        p.setProperty("count." + pkg,
                Long.toString(pickCount(p, pkg) + 1));
        p.setProperty("last." + pkg, Long.toString(System.currentTimeMillis()));
        try {
            save(usageFile(ctx), p);
        } catch (IOException ignored) {
            // A lost suggestion is not worth stopping the user.
        }
    }

    /** How many times this app was picked. */
    static int pickCount(Properties p, String pkg) {
        try {
            return Integer.parseInt(p.getProperty("count." + pkg, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** When this app was last picked, in milliseconds; 0 if never. */
    static long lastPick(Properties p, String pkg) {
        try {
            return Long.parseLong(p.getProperty("last." + pkg, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Loads a clone's saved settings; empty if there are none. */
    static Properties loadClone(Context ctx, String pkg) {
        Properties p = new Properties();
        File f = cloneFile(ctx, pkg);
        if (f.isFile()) {
            try (InputStream in = new FileInputStream(f)) {
                p.load(in);
            } catch (IOException e) {
                p.clear();
            }
        }
        return p;
    }

    /** Deletes a clone's saved settings, so new values must be made. */
    static boolean deleteClone(Context ctx, String pkg) {
        File f = cloneFile(ctx, pkg);
        return !f.exists() || f.delete();
    }

    static void saveClone(Context ctx, String pkg, Properties p) throws IOException {
        save(cloneFile(ctx, pkg), p);
    }

    private static void save(File f, Properties p) throws IOException {
        File dir = f.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create " + dir);
        }
        try (OutputStream out = new FileOutputStream(f)) {
            p.store(out, "Rothy");
        }
    }
}
