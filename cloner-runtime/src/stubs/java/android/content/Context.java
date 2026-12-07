package android.content;

import android.content.pm.PackageManager;
import android.content.res.Resources;

/** Compile-time stub. */
public abstract class Context {
    public abstract ContentResolver getContentResolver();

    public abstract String getPackageName();

    public abstract PackageManager getPackageManager();

    public abstract Context getApplicationContext();

    public abstract Resources getResources();

    public final <T> T getSystemService(Class<T> serviceClass) {
        throw new RuntimeException("stub");
    }
}
