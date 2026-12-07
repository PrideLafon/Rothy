package dev.rothy.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

/** Opens the system's uninstall screen for a clone. */
final class Uninstall {
    private Uninstall() {
    }

    static void start(Activity a, String pkg) {
        Uri uri = Uri.parse("package:" + pkg);
        try {
            a.startActivity(new Intent(Intent.ACTION_DELETE, uri));
        } catch (ActivityNotFoundException | SecurityException e) {
            // Some phones lack the screen: the app's settings page has an
            // Uninstall button too.
            a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri));
        }
    }
}
