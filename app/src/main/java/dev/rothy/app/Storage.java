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
        File f = cloneFile(ctx, pkg);
        File dir = f.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create " + dir);
        }
        try (OutputStream out = new FileOutputStream(f)) {
            p.store(out, "Clone " + pkg);
        }
    }
}
