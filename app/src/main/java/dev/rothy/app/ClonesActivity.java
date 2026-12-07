package dev.rothy.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import dev.rothy.cloner.SpoofConfig;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;

/**
 * Every installed clone, its identity, and whether the original app has a
 * newer version. Outdated clones can be rebuilt one by one or all in a row.
 */
public class ClonesActivity extends Activity {
    private static final int REQUEST_UPDATE = 1;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Clone> clones = new ArrayList<>();
    private final Deque<Clone> queue = new ArrayDeque<>();
    private CloneAdapter adapter;
    private Button updateAll;

    /** One installed clone. */
    static final class Clone {
        String pkg;
        String original;
        int number;
        String label;
        Drawable icon;
        String version;
        boolean originalInstalled;
        boolean outdated;
        String identity;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_clones);
        setTitle(R.string.my_clones);
        updateAll = findViewById(R.id.update_all);
        updateAll.setOnClickListener(v -> startUpdateAll());
        ListView list = findViewById(R.id.list);
        adapter = new CloneAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> showActions(clones.get(pos)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (queue.isEmpty()) {
            load();
        }
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private void load() {
        worker.execute(() -> {
            List<Clone> found = scan();
            main.post(() -> {
                clones.clear();
                clones.addAll(found);
                adapter.notifyDataSetChanged();
                findViewById(R.id.empty).setVisibility(found.isEmpty() ? View.VISIBLE : View.GONE);
                int outdated = 0;
                for (Clone c : found) {
                    outdated += c.outdated ? 1 : 0;
                }
                updateAll.setVisibility(outdated > 0 ? View.VISIBLE : View.GONE);
                updateAll.setText(getString(R.string.update_all, outdated));
            });
        });
    }

    private List<Clone> scan() {
        PackageManager pm = getPackageManager();
        List<Clone> out = new ArrayList<>();
        for (PackageInfo info : pm.getInstalledPackages(0)) {
            Matcher m = MainActivity.CLONE_PKG.matcher(info.packageName);
            if (!m.matches()) {
                continue;
            }
            Clone c = new Clone();
            c.pkg = info.packageName;
            c.original = m.group(1);
            c.number = Integer.parseInt(m.group(2));
            ApplicationInfo ai = info.applicationInfo;
            c.label = ai != null ? String.valueOf(ai.loadLabel(pm)) : c.pkg;
            c.icon = ai != null ? ai.loadIcon(pm) : null;
            c.version = info.versionName;
            try {
                PackageInfo orig = pm.getPackageInfo(c.original, 0);
                c.originalInstalled = true;
                c.outdated = versionCode(orig) > versionCode(info);
            } catch (PackageManager.NameNotFoundException e) {
                c.originalInstalled = false;
            }
            c.identity = describe(Storage.loadClone(this, c.pkg));
            out.add(c);
        }
        Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return out;
    }

    @SuppressWarnings("deprecation")
    private static long versionCode(PackageInfo p) {
        return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
    }

    /** One line about the clone's identity, e.g. "Pixel 8 · fr-FR · Asia/Tokyo". */
    private String describe(Properties p) {
        if (Boolean.parseBoolean(p.getProperty("safe"))) {
            return getString(R.string.identity_safe);
        }
        SpoofConfig c = SpoofConfig.fromProperties(p);
        if (c.isEmpty()) {
            return getString(R.string.identity_unknown);
        }
        List<String> parts = new ArrayList<>();
        parts.add(c.model != null ? c.model : getString(R.string.identity_real_device));
        if (c.language != null) {
            parts.add(c.language);
        }
        if (c.timeZone != null) {
            parts.add(c.timeZone);
        }
        if (c.location) {
            parts.add(String.format(java.util.Locale.ROOT, "%.3f, %.3f", c.latitude, c.longitude));
        }
        return android.text.TextUtils.join(" · ", parts);
    }

    private void showActions(Clone c) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (c.originalInstalled) {
            labels.add(getString(c.outdated ? R.string.update_now : R.string.rebuild));
            actions.add(() -> startActivityForResult(updateIntent(c, false), REQUEST_UPDATE));
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage(c.pkg);
        if (launch != null) {
            labels.add(getString(R.string.open));
            actions.add(() -> startActivity(launch));
        }
        labels.add(getString(R.string.uninstall));
        actions.add(() -> startActivity(new Intent(Intent.ACTION_DELETE,
                Uri.parse("package:" + c.pkg))));
        new AlertDialog.Builder(this)
                .setTitle(c.label)
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .show();
    }

    private Intent updateIntent(Clone c, boolean auto) {
        return new Intent(this, CloneActivity.class)
                .putExtra(CloneActivity.EXTRA_PACKAGE, c.original)
                .putExtra(CloneActivity.EXTRA_NUMBER, c.number)
                .putExtra(CloneActivity.EXTRA_AUTO, auto);
    }

    private void startUpdateAll() {
        queue.clear();
        for (Clone c : clones) {
            if (c.outdated) {
                queue.add(c);
            }
        }
        next();
    }

    private void next() {
        Clone c = queue.poll();
        if (c == null) {
            load();
            return;
        }
        Toast.makeText(this, getString(R.string.updating, c.label), Toast.LENGTH_SHORT).show();
        startActivityForResult(updateIntent(c, true), REQUEST_UPDATE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_UPDATE || queue.isEmpty()) {
            queue.clear();
            return;
        }
        if (resultCode == RESULT_OK) {
            next();
        } else {
            // The user backed out or an install failed: stop, don't push on.
            queue.clear();
            Toast.makeText(this, R.string.update_all_stopped, Toast.LENGTH_LONG).show();
        }
    }

    private final class CloneAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return clones.size();
        }

        @Override
        public Clone getItem(int position) {
            return clones.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View view, ViewGroup parent) {
            if (view == null) {
                view = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_app, parent, false);
            }
            Clone c = getItem(position);
            ((ImageView) view.findViewById(R.id.icon)).setImageDrawable(c.icon);
            ((TextView) view.findViewById(R.id.label)).setText(c.label);
            String status = c.originalInstalled
                    ? getString(R.string.clone_of, c.number, c.original,
                            c.version != null ? c.version : "?")
                    : getString(R.string.original_gone, c.original);
            ((TextView) view.findViewById(R.id.pkg)).setText(status + "\n" + c.identity);
            TextView badge = view.findViewById(R.id.badge);
            badge.setText(R.string.update_badge);
            badge.setVisibility(c.outdated ? View.VISIBLE : View.GONE);
            return view;
        }
    }
}
