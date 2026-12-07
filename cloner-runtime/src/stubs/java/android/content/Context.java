package android.content;

import android.content.pm.PackageManager;

/** Compile-time stub. */
public abstract class Context {
    public abstract ContentResolver getContentResolver();

    public abstract String getPackageName();

    public abstract PackageManager getPackageManager();
}
