package android.content;

import android.database.Cursor;
import android.net.Uri;

/** Compile-time stub. */
public abstract class ContentProvider {
    public final Context getContext() {
        throw new RuntimeException("stub");
    }

    public abstract boolean onCreate();

    public abstract Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder);

    public abstract String getType(Uri uri);

    public abstract Uri insert(Uri uri, ContentValues values);

    public abstract int delete(Uri uri, String selection, String[] selectionArgs);

    public abstract int update(Uri uri, ContentValues values, String selection,
            String[] selectionArgs);
}
