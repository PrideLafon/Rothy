package android.content.pm;

/** Compile-time stub. */
public abstract class PackageManager {
    /** Stub. */
    public static class NameNotFoundException extends Exception {
    }

    public abstract PackageInfo getPackageInfo(String packageName, int flags)
            throws NameNotFoundException;

    public abstract ProviderInfo resolveContentProvider(String authority, int flags);
}
