package dev.rothy.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Receives crash reports from clones (sent by their injected crash catcher)
 * and stores them for {@link CrashesActivity}. Only clones may report, and
 * the sender is identified by Android, not by what it claims.
 */
public class CrashReportProvider extends ContentProvider {
    /** At most this many reports are kept. */
    static final int MAX_REPORTS = 50;
    private static final int MAX_CHARS = 60_000;

    /** Directory that holds the reports. */
    static File dir(android.content.Context ctx) {
        return new File(ctx.getFilesDir(), "crashes");
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        String caller = getCallingPackage();
        if (caller == null || !MainActivity.CLONE_PKG.matcher(caller).matches()) {
            return null;
        }
        String report = values == null ? null : values.getAsString("report");
        if (report == null || report.isEmpty()) {
            return null;
        }
        if (report.length() > MAX_CHARS) {
            report = report.substring(0, MAX_CHARS);
        }
        File dir = dir(getContext());
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return null;
        }
        File out = new File(dir, caller + "-" + System.currentTimeMillis() + ".txt");
        try (FileOutputStream os = new FileOutputStream(out)) {
            os.write(report.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
        prune(dir);
        return Uri.fromFile(out);
    }

    /** Deletes the oldest reports beyond {@link #MAX_REPORTS}. */
    private static void prune(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= MAX_REPORTS) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (int i = 0; i < files.length - MAX_REPORTS; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
            String[] selectionArgs) {
        return 0;
    }
}
