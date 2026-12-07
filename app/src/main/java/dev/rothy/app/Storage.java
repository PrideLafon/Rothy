package dev.rothy.app;

import android.content.Context;
import java.io.File;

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
}
