package dev.rothy.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import dev.rothy.cloner.Backup;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Backs up and restores the signing key and clone identities as one
 * password-encrypted file, using the system file picker.
 */
final class BackupHelper {
    static final int REQUEST_SAVE = 101;
    static final int REQUEST_OPEN = 102;
    private static final int MAX_BACKUP_BYTES = 8 << 20;

    private final Activity activity;
    private final Executor worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private char[] pendingPassword;

    BackupHelper(Activity activity) {
        this.activity = activity;
    }

    // ---- backup -------------------------------------------------------------------

    /** Asks for a password, then for where to save the backup. */
    void startBackup() {
        if (!Storage.keystore(activity).isFile()) {
            toast(R.string.backup_nothing);
            return;
        }
        EditText pw = passwordField(R.string.password);
        EditText again = passwordField(R.string.password_again);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 16, 48, 0);
        box.addView(pw);
        box.addView(again);
        new AlertDialog.Builder(activity)
                .setTitle(R.string.backup_title)
                .setMessage(R.string.backup_message)
                .setView(box)
                .setPositiveButton(R.string.next, (d, w) -> {
                    String p = pw.getText().toString();
                    if (p.length() < Backup.MIN_PASSWORD) {
                        toast(R.string.password_short);
                    } else if (!p.equals(again.getText().toString())) {
                        toast(R.string.password_mismatch);
                    } else {
                        pendingPassword = p.toCharArray();
                        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
                                .format(new Date());
                        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("application/octet-stream")
                                .putExtra(Intent.EXTRA_TITLE, "rothy-backup-" + date + ".rothy");
                        activity.startActivityForResult(i, REQUEST_SAVE);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void writeBackup(Uri uri, char[] password) {
        worker.execute(() -> {
            try {
                Map<String, byte[]> files = new LinkedHashMap<>();
                files.put("clones.p12", Files.readAllBytes(Storage.keystore(activity).toPath()));
                File[] ids = Storage.identities(activity).listFiles();
                int count = 0;
                if (ids != null) {
                    for (File f : ids) {
                        if (f.getName().matches("[A-Za-z0-9_.]+\\.properties")) {
                            files.put("identities/" + f.getName(),
                                    Files.readAllBytes(f.toPath()));
                            count++;
                        }
                    }
                }
                files.put("backup.properties", ("format=1\ncreated="
                        + System.currentTimeMillis() + "\nidentities=" + count + "\n")
                        .getBytes(StandardCharsets.UTF_8));
                byte[] data = Backup.encrypt(files, password);
                try (OutputStream out = activity.getContentResolver().openOutputStream(uri)) {
                    if (out == null) {
                        throw new IOException("Cannot write to the chosen file");
                    }
                    out.write(data);
                }
                int n = count;
                main.post(() -> toast(activity.getString(R.string.backup_done, n)));
            } catch (Exception e) {
                main.post(() -> toast(activity.getString(R.string.backup_failed, e.getMessage())));
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    // ---- restore ------------------------------------------------------------------

    /** Asks for a backup file, then its password. */
    void startRestore() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        activity.startActivityForResult(i, REQUEST_OPEN);
    }

    private void askRestorePassword(Uri uri) {
        EditText pw = passwordField(R.string.password);
        LinearLayout box = new LinearLayout(activity);
        box.setPadding(48, 16, 48, 0);
        box.addView(pw, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(activity)
                .setTitle(R.string.restore_title)
                .setView(box)
                .setPositiveButton(R.string.restore, (d, w) ->
                        decrypt(uri, pw.getText().toString().toCharArray()))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void decrypt(Uri uri, char[] password) {
        worker.execute(() -> {
            try {
                Map<String, byte[]> files = Backup.decrypt(read(uri), password);
                byte[] key = files.get("clones.p12");
                if (key == null) {
                    throw new IOException("The backup has no signing key");
                }
                String incoming = fingerprint(key);
                File current = Storage.keystore(activity);
                boolean replacesKey = current.isFile()
                        && !incoming.equals(fingerprint(Files.readAllBytes(current.toPath())));
                main.post(() -> {
                    if (replacesKey) {
                        new AlertDialog.Builder(activity)
                                .setTitle(R.string.restore_replace_title)
                                .setMessage(R.string.restore_replace_message)
                                .setPositiveButton(R.string.restore, (d, w) -> apply(files))
                                .setNegativeButton(android.R.string.cancel, null)
                                .show();
                    } else {
                        apply(files);
                    }
                });
            } catch (Exception e) {
                main.post(() -> toast(e.getMessage()));
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    private void apply(Map<String, byte[]> files) {
        worker.execute(() -> {
            try {
                File ids = Storage.identities(activity);
                if (!ids.isDirectory() && !ids.mkdirs()) {
                    throw new IOException("Cannot create " + ids);
                }
                int count = 0;
                for (Map.Entry<String, byte[]> f : files.entrySet()) {
                    File dest;
                    if (f.getKey().equals("clones.p12")) {
                        dest = Storage.keystore(activity);
                    } else if (f.getKey().startsWith("identities/")) {
                        dest = new File(ids, f.getKey().substring("identities/".length()));
                        count++;
                    } else {
                        continue;
                    }
                    File tmp = new File(dest.getPath() + ".tmp");
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        out.write(f.getValue());
                    }
                    if (!tmp.renameTo(dest)) {
                        throw new IOException("Cannot write " + dest.getName());
                    }
                }
                int n = count;
                main.post(() -> toast(activity.getString(R.string.restore_done, n)));
            } catch (IOException e) {
                main.post(() -> toast(e.getMessage()));
            }
        });
    }

    /** SHA-256 of the key's certificate, to tell whether two keys differ. */
    private static String fingerprint(byte[] keystore) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(new ByteArrayInputStream(keystore), Storage.KEY_PASSWORD);
        Certificate cert = ks.getCertificate(ks.aliases().nextElement());
        byte[] d = MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
        StringBuilder sb = new StringBuilder();
        for (byte b : d) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private byte[] read(Uri uri) throws IOException {
        try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("Cannot open the chosen file");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) {
                if (out.size() + n > MAX_BACKUP_BYTES) {
                    throw new IOException("Not a Rothy backup file");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    // ---- plumbing -----------------------------------------------------------------

    /** Call from the activity's onActivityResult. */
    boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_SAVE && requestCode != REQUEST_OPEN) {
            return false;
        }
        Uri uri = data == null ? null : data.getData();
        if (requestCode == REQUEST_SAVE) {
            char[] pw = pendingPassword;
            pendingPassword = null;
            if (resultCode == Activity.RESULT_OK && uri != null && pw != null) {
                writeBackup(uri, pw);
            } else if (pw != null) {
                Arrays.fill(pw, '\0');
            }
        } else if (resultCode == Activity.RESULT_OK && uri != null) {
            askRestorePassword(uri);
        }
        return true;
    }

    private EditText passwordField(int hint) {
        EditText e = new EditText(activity);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    private void toast(int res) {
        Toast.makeText(activity, res, Toast.LENGTH_LONG).show();
    }

    private void toast(String msg) {
        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show();
    }
}
