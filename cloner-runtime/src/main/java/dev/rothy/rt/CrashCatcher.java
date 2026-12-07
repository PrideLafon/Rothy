package dev.rothy.rt;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Catches crashes in a clone and sends the report to the Rothy app.
 *
 * <p>The cloner registers this class as a content provider in the clone's
 * manifest. Android creates providers before the app's own code runs, so
 * the handler is in place from the very start. The report stays on the
 * phone: it is handed to Rothy (which shows it to the user) and written to
 * logcat. After reporting, the app's previous handler runs as usual.
 *
 * <p>It is also where a clone's language and time zone are set (see
 * {@link Startup}), since it runs first.
 */
public final class CrashCatcher extends ContentProvider {
    /** Authority of the provider in the Rothy app that receives reports. */
    static final String ROTHY_AUTHORITY = "dev.rothy.app.crashes";
    private static final String TAG = "RothyCrash";
    private static final int MAX_CHARS = 60_000;

    @Override
    public boolean onCreate() {
        Context ctx = getContext();
        if (ctx != null) {
            Startup.apply(ctx);
        }
        if (ctx != null && Cfg.CRASH_REPORTS) {
            Thread.UncaughtExceptionHandler previous =
                    Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Handler(ctx, previous));
        }
        return true;
    }

    /** Wraps the app's previous handler. */
    static final class Handler implements Thread.UncaughtExceptionHandler {
        private final Context ctx;
        private final Thread.UncaughtExceptionHandler previous;

        Handler(Context ctx, Thread.UncaughtExceptionHandler previous) {
            this.ctx = ctx;
            this.previous = previous;
        }

        @Override
        public void uncaughtException(Thread thread, Throwable error) {
            try {
                report(ctx, thread, error);
            } catch (Throwable ignored) {
                // Never let reporting hide the real crash.
            }
            if (previous != null) {
                previous.uncaughtException(thread, error);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        }
    }

    static void report(Context ctx, Thread thread, Throwable error) {
        String text = format(ctx, thread, error);
        Log.e(TAG, text);
        ContentValues values = new ContentValues();
        values.put("report", text);
        try {
            ctx.getContentResolver().insert(
                    Uri.parse("content://" + ROTHY_AUTHORITY + "/report"), values);
        } catch (RuntimeException e) {
            // Rothy is not installed or cannot see this clone: logcat only.
            Log.e(TAG, "Could not send the report to Rothy: " + e);
        }
    }

    static String format(Context ctx, Thread thread, Throwable error) {
        String version = "?";
        try {
            version = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            // keep "?"
        }
        StringWriter trace = new StringWriter();
        error.printStackTrace(new PrintWriter(trace));
        StringBuilder sb = new StringBuilder()
                .append("Rothy crash report\n")
                .append("Clone:   ").append(ctx.getPackageName())
                .append(" (version ").append(version).append(")\n")
                .append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
                .append("Device:  ").append(Build.MANUFACTURER).append(' ')
                .append(Build.MODEL).append('\n')
                .append("Thread:  ").append(thread.getName()).append('\n')
                .append("Time:    ").append(new SimpleDateFormat(
                        "yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(new Date()))
                .append("\n\n")
                .append(trace);
        return sb.length() > MAX_CHARS ? sb.substring(0, MAX_CHARS) : sb.toString();
    }

    // This provider holds no data; it exists only to start early.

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
    public Uri insert(Uri uri, ContentValues values) {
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
