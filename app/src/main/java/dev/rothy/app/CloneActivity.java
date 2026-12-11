package dev.rothy.app;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import dev.rothy.cloner.ApkCloner;
import dev.rothy.cloner.DevicePreset;
import dev.rothy.cloner.SpoofConfig;
import dev.rothy.cloner.sign.SigningKey;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Options for one clone, then clones and installs it. */
public class CloneActivity extends Activity {
    static final String EXTRA_PACKAGE = "package";
    static final String EXTRA_NUMBER = "number";
    /** Start cloning right away and close once installed (used by "Update all"). */
    static final String EXTRA_AUTO = "auto";
    private static final String ACTION_INSTALL_STATUS = "dev.rothy.cloner.INSTALL_STATUS";
    /** Spinner positions before and after the presets. */
    private static final int PRESET_RANDOM = 0;
    /** Saved state keys, so the identity choice survives a screen recreation. */
    private static final String STATE_RESET_IDENTITY = "resetIdentity";
    private static final String STATE_RESET_CHOSEN = "resetIdentityChosen";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private ApplicationInfo app;
    private String appLabel;
    private EditText number;
    private EditText label;
    private TextView targetPkg;
    private Switch ownIdentity;
    private Spinner preset;
    private EditText androidId;
    private Switch fakeLocation;
    private EditText lat;
    private EditText lng;
    private CheckBox resetIdentity;
    /** True once the user ticks or unticks "Forget saved identity" by hand. */
    private boolean resetIdentityChosen;
    /** Guards the checkbox while the code sets it, so it is not a user choice. */
    private boolean updatingResetIdentity;
    private Switch crashReporter;
    private Switch safeClone;
    private Switch colorIcon;
    private EditText language;
    private EditText timeZone;
    private Button cloneButton;
    private ProgressBar progress;
    private TextView log;
    private String autoLabel = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_clone);
        String pkg = getIntent().getStringExtra(EXTRA_PACKAGE);
        try {
            app = getPackageManager().getApplicationInfo(pkg, 0);
        } catch (PackageManager.NameNotFoundException | NullPointerException e) {
            finish();
            return;
        }
        appLabel = String.valueOf(app.loadLabel(getPackageManager()));
        setTitle(appLabel);
        ((ImageView) findViewById(R.id.icon)).setImageDrawable(app.loadIcon(getPackageManager()));
        ((TextView) findViewById(R.id.title)).setText(appLabel);
        int splits = app.splitSourceDirs == null ? 0 : app.splitSourceDirs.length;
        ((TextView) findViewById(R.id.subtitle)).setText(app.packageName
                + (splits > 0 ? "  ·  " + (splits + 1) + " APK files" : ""));

        number = findViewById(R.id.number);
        label = findViewById(R.id.label);
        targetPkg = findViewById(R.id.target_pkg);
        ownIdentity = findViewById(R.id.own_identity);
        preset = findViewById(R.id.preset);
        androidId = findViewById(R.id.android_id);
        fakeLocation = findViewById(R.id.fake_location);
        lat = findViewById(R.id.lat);
        lng = findViewById(R.id.lng);
        resetIdentity = findViewById(R.id.reset_identity);
        crashReporter = findViewById(R.id.crash_reporter);
        safeClone = findViewById(R.id.safe_clone);
        resetIdentity.setOnCheckedChangeListener((b, on) -> {
            if (updatingResetIdentity) {
                return;
            }
            resetIdentityChosen = true;
            if (on) {
                // Delete the saved identity now, so this clone number can never
                // get the old values back, even if the number does not change.
                forgetSavedIdentity();
                onNumberChanged();
            } else {
                fillIdentityForm();
            }
        });
        colorIcon = findViewById(R.id.color_icon);
        language = findViewById(R.id.language);
        timeZone = findViewById(R.id.time_zone);
        safeClone.setOnCheckedChangeListener((b, on) -> findViewById(R.id.identity_block)
                .setVisibility(on ? View.GONE : View.VISIBLE));
        cloneButton = findViewById(R.id.clone);
        progress = findViewById(R.id.progress);
        log = findViewById(R.id.log);

        List<String> presets = new ArrayList<>();
        presets.add(getString(R.string.preset_random));
        for (DevicePreset p : DevicePreset.ALL) {
            presets.add(p.marketingName);
        }
        presets.add(getString(R.string.preset_real));
        preset.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, presets));

        fakeLocation.setOnCheckedChangeListener((b, on) ->
                findViewById(R.id.location_row).setVisibility(on ? View.VISIBLE : View.GONE));
        findViewById(R.id.location_row).setVisibility(View.GONE);

        number.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                onNumberChanged();
            }
        });
        int n = getIntent().getIntExtra(EXTRA_NUMBER, firstFreeNumber());
        number.setText(String.valueOf(n));
        cloneButton.setOnClickListener(v -> startClone());
        if (getIntent().getBooleanExtra(EXTRA_AUTO, false) && state == null) {
            main.post(this::startClone);
        }
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        // Keep "Forget saved identity" through a rotation or a screen recreation.
        state.putBoolean(STATE_RESET_IDENTITY, resetIdentity.isChecked());
        state.putBoolean(STATE_RESET_CHOSEN, resetIdentityChosen);
    }

    @Override
    protected void onRestoreInstanceState(Bundle state) {
        super.onRestoreInstanceState(state);
        resetIdentityChosen = state.getBoolean(STATE_RESET_CHOSEN);
        updatingResetIdentity = true;
        resetIdentity.setChecked(state.getBoolean(STATE_RESET_IDENTITY));
        updatingResetIdentity = false;
        fillIdentityForm();
    }

    // ---- form ---------------------------------------------------------------------

    private int cloneNumber() {
        try {
            return Math.max(1, Integer.parseInt(number.getText().toString()));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private String clonePackage() {
        return ApkCloner.clonePackage(app.packageName, cloneNumber());
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private int firstFreeNumber() {
        // A number is only taken while its clone is installed. An uninstalled
        // clone gives its number back, so the count never grows forever.
        // The old identity of that number stays on disk, but a new clone gets
        // a new identity unless the user asks for the old one.
        int n = 1;
        while (isInstalled(ApkCloner.clonePackage(app.packageName, n))) {
            n++;
        }
        return n;
    }

    /** Updates the target package, default label and saved identity. */
    private void onNumberChanged() {
        String pkg = clonePackage();
        boolean exists = isInstalled(pkg);
        targetPkg.setText(exists ? getString(R.string.will_update, pkg) : pkg);
        // Every copy keeps the plain app name on the home screen. The coloured
        // icon and the clone list tell copies apart. A number here would reach
        // "Chat 87" after a while, which looks wrong.
        String newAuto = appLabel;
        if (label.getText().toString().equals(autoLabel)) {
            label.setText(newAuto);
        }
        autoLabel = newAuto;

        Properties settings = Storage.loadClone(this, pkg);
        String savedLabel = settings.getProperty("label");
        // Older versions saved names like "Chat 2". Drop that number, so an
        // update of an old clone also gets the plain name. Real custom names
        // are left alone.
        if (savedLabel != null && savedLabel.equals(appLabel + " " + cloneNumber())) {
            savedLabel = null;
        }
        if (exists && savedLabel != null && label.getText().toString().equals(newAuto)) {
            label.setText(savedLabel);
            autoLabel = savedLabel;
        }
        safeClone.setChecked(Boolean.parseBoolean(settings.getProperty("safe")));
        colorIcon.setChecked(!"false".equals(settings.getProperty("iconColor")));
        // A clone that was uninstalled gets a new identity by default, so the
        // app's servers see a new phone. Untick to bring the old one back.
        // Never undo a choice the user made by hand: changing the clone number
        // after ticking the box must not bring the old identity back.
        updatingResetIdentity = true;
        if (!resetIdentityChosen) {
            resetIdentity.setChecked(!exists && !settings.isEmpty());
        }
        updatingResetIdentity = false;
        fillIdentityForm();
    }

    /** Deletes the saved identity and settings of this clone number. */
    private void forgetSavedIdentity() {
        if (!Storage.deleteClone(this, clonePackage())) {
            Toast.makeText(this, R.string.forget_failed, Toast.LENGTH_LONG).show();
        }
    }

    /** Shows the saved identity in the form, or an empty form if it is ignored. */
    private void fillIdentityForm() {
        String pkg = clonePackage();
        SpoofConfig saved = resetIdentity.isChecked() ? null : loadIdentity(pkg);
        androidId.setText(saved != null && saved.androidId != null ? saved.androidId : "");
        preset.setSelection(PRESET_RANDOM);
        if (saved != null && saved.model != null) {
            for (int i = 0; i < DevicePreset.ALL.size(); i++) {
                if (DevicePreset.ALL.get(i).model.equals(saved.model)) {
                    preset.setSelection(i + 1);
                }
            }
        }
        language.setText(saved != null && saved.language != null ? saved.language : "");
        timeZone.setText(saved != null && saved.timeZone != null ? saved.timeZone : "");
        fakeLocation.setChecked(saved != null && saved.location);
        if (saved != null && saved.location) {
            lat.setText(String.valueOf(saved.latitude));
            lng.setText(String.valueOf(saved.longitude));
        }
    }

    /** Builds the identity from the saved one and the form. */
    private SpoofConfig buildIdentity(String pkg) {
        SpoofConfig saved = resetIdentity.isChecked() ? null : loadIdentity(pkg);
        SpoofConfig cfg = saved != null ? saved : new SpoofConfig();
        int sel = preset.getSelectedItemPosition();
        boolean realDevice = sel == DevicePreset.ALL.size() + 1;
        if (sel > PRESET_RANDOM && !realDevice) {
            cfg.applyPreset(DevicePreset.ALL.get(sel - 1));
        }
        String id = androidId.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        if (id.matches("[0-9a-f]{16}")) {
            cfg.androidId = id;
        } else if (!id.isEmpty()) {
            throw new IllegalArgumentException("Android ID must be 16 hex digits");
        }
        if (ownIdentity.isChecked()) {
            cfg.randomizeIdentity(new SecureRandom());
        }
        if (realDevice) {
            cfg.model = null;
            cfg.manufacturer = null;
            cfg.brand = null;
            cfg.device = null;
            cfg.product = null;
            cfg.hardware = null;
            cfg.board = null;
            cfg.fingerprint = null;
        }
        cfg.location = fakeLocation.isChecked();
        if (cfg.location) {
            try {
                cfg.latitude = Double.parseDouble(lat.getText().toString().trim());
                cfg.longitude = Double.parseDouble(lng.getText().toString().trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Enter a latitude and longitude");
            }
            if (Math.abs(cfg.latitude) > 90 || Math.abs(cfg.longitude) > 180) {
                throw new IllegalArgumentException("Location out of range");
            }
        }
        String lang = language.getText().toString().trim();
        cfg.language = lang.isEmpty() ? null : SpoofConfig.checkLanguage(lang);
        String tz = timeZone.getText().toString().trim();
        cfg.timeZone = tz.isEmpty() ? null : SpoofConfig.checkTimeZone(tz);
        return cfg;
    }


    private SpoofConfig loadIdentity(String pkg) {
        Properties p = Storage.loadClone(this, pkg);
        return p.isEmpty() ? null : SpoofConfig.fromProperties(p);
    }

    // ---- cloning ------------------------------------------------------------------

    private void startClone() {
        if (!getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, R.string.allow_install, Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        String pkg = clonePackage();
        SpoofConfig cfg;
        try {
            cfg = safeClone.isChecked() ? new SpoofConfig() : buildIdentity(pkg);
        } catch (IllegalArgumentException e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        String cloneLabel = label.getText().toString().trim();
        boolean reportCrashes = crashReporter.isChecked();
        boolean safe = safeClone.isChecked();
        Integer iconColor = colorIcon.isChecked()
                ? ApkCloner.iconColorFor(cloneNumber()) : null;
        setBusy(true);
        log.setText("");
        worker.execute(() -> {
            try {
                runClone(pkg, cloneLabel.isEmpty() ? null : cloneLabel, cfg, reportCrashes, safe,
                        iconColor);
            } catch (Throwable t) {
                append("FAILED: " + t);
                main.post(() -> setBusy(false));
            }
        });
    }

    private void runClone(String pkg, String cloneLabel, SpoofConfig cfg,
            boolean reportCrashes, boolean safe, Integer iconColor) throws Exception {
        File out = new File(getCacheDir(), "clones");
        deleteTree(out);
        ApkCloner.Request req = new ApkCloner.Request();
        req.inputs.add(new File(app.sourceDir));
        if (app.splitSourceDirs != null) {
            for (String s : app.splitSourceDirs) {
                req.inputs.add(new File(s));
            }
        }
        req.outputDir = out;
        req.newPackage = pkg;
        req.label = cloneLabel;
        req.spoof = cfg;
        req.crashReporter = reportCrashes;
        req.translateNames = !safe;
        req.iconColor = iconColor;
        req.threads = 2; // keep memory use reasonable on phones
        append("Signing key...");
        req.key = SigningKey.loadOrCreate(Storage.keystore(this), Storage.KEY_PASSWORD);

        long start = System.currentTimeMillis();
        ApkCloner.Result r = new ApkCloner(this::append).clone(req);
        // Saved even for a safe clone, so an update rebuilds it the same way.
        Properties settings = safe ? new Properties() : cfg.toProperties();
        if (safe) {
            settings.setProperty("safe", "true");
        }
        if (cloneLabel != null) {
            settings.setProperty("label", cloneLabel);
        }
        settings.setProperty("iconColor", String.valueOf(iconColor != null));
        Storage.saveClone(this, pkg, settings);
        append(String.format(java.util.Locale.ROOT, "Built in %.1f s",
                (System.currentTimeMillis() - start) / 1000.0));
        for (Map.Entry<String, Integer> e : r.codeChanges.entrySet()) {
            append("  redirected " + e.getKey() + " ×" + e.getValue());
        }
        Properties p = cfg.toProperties();
        for (String k : new java.util.TreeSet<>(p.stringPropertyNames())) {
            append("  " + k + " = " + p.getProperty(k));
        }
        for (String w : r.warnings) {
            append("  WARNING: " + w);
        }
        append("Installing...");
        install(pkg, r.outputs);
    }

    /** Installs the base and split APKs together in one session. */
    private void install(String pkg, List<File> apks) throws IOException {
        PackageInstaller pi = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(pkg);
        int id = pi.createSession(params);
        try (PackageInstaller.Session session = pi.openSession(id)) {
            for (File apk : apks) {
                try (InputStream in = new FileInputStream(apk);
                        OutputStream os = session.openWrite(apk.getName(), 0, apk.length())) {
                    byte[] buf = new byte[65536];
                    for (int n; (n = in.read(buf)) > 0; ) {
                        os.write(buf, 0, n);
                    }
                    session.fsync(os);
                }
            }
            Intent intent = new Intent(this, CloneActivity.class)
                    .setAction(ACTION_INSTALL_STATUS)
                    .putExtra(EXTRA_PACKAGE, app.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pending = PendingIntent.getActivity(this, id, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            session.commit(pending.getIntentSender());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!ACTION_INSTALL_STATUS.equals(intent.getAction())) {
            return;
        }
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION:
                @SuppressWarnings("deprecation")
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    startActivity(confirm);
                }
                return;
            case PackageInstaller.STATUS_SUCCESS:
                append(getString(R.string.installed_long));
                Toast.makeText(this, R.string.installed, Toast.LENGTH_SHORT).show();
                if (getIntent().getBooleanExtra(EXTRA_AUTO, false)) {
                    setResult(RESULT_OK);
                    finish();
                    return;
                }
                // The new identity is saved: show it again and drop the
                // one-off "forget" choice.
                resetIdentityChosen = false;
                onNumberChanged();
                break;
            default:
                append("Install failed: " + message);
                if (message != null && message.contains("UPDATE_INCOMPATIBLE")) {
                    append("This clone was signed with a different key. Uninstall it "
                            + "first (its data will be lost), then clone again.");
                }
                break;
        }
        setBusy(false);
    }

    private void setBusy(boolean busy) {
        cloneButton.setEnabled(!busy);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void append(String line) {
        main.post(() -> log.append(line + "\n"));
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) {
                deleteTree(c);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
