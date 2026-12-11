package dev.rothy.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lists installed apps; tapping one opens the clone screen. */
public class MainActivity extends Activity {
    /** Matches clone package names such as {@code com.app.clone3}. */
    static final Pattern CLONE_PKG = Pattern.compile("(.+)\\.clone(\\d+)");

    private static final int MENU_CRASHES = 1;
    private static final int MENU_BACKUP = 2;
    private static final int MENU_RESTORE = 3;
    private static final int MENU_CLONES = 4;

    private BackupHelper backup;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<AppEntry> all = new ArrayList<>();
    private final List<AppEntry> shown = new ArrayList<>();
    private final List<AppEntry> suggested = new ArrayList<>();
    /** Pick counts of the apps, to suggest the most used ones first. */
    private Properties usage = new Properties();
    private AppAdapter adapter;
    private EditText search;
    private CheckBox showSystem;
    private ProgressBar loading;

    /** One row in the list. */
    static final class AppEntry {
        final String pkg;
        final String label;
        final boolean system;
        final boolean clone;
        Drawable icon;

        AppEntry(String pkg, String label, boolean system) {
            this.pkg = pkg;
            this.label = label;
            this.system = system;
            this.clone = CLONE_PKG.matcher(pkg).matches();
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        backup = new BackupHelper(this);
        search = findViewById(R.id.search);
        showSystem = findViewById(R.id.show_system);
        loading = findViewById(R.id.loading);
        ListView list = findViewById(R.id.apps);
        adapter = new AppAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            AppEntry e = adapter.appAt(position);
            if (e != null) {
                open(e);
            }
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            AppEntry e = shown.get(position);
            if (!e.clone) {
                return false;
            }
            new android.app.AlertDialog.Builder(this)
                    .setTitle(e.label)
                    .setItems(new String[] {getString(R.string.update_now),
                        getString(R.string.uninstall)}, (d, which) -> {
                            if (which == 0) {
                                open(e);
                            } else {
                                Uninstall.start(this, e.pkg);
                            }
                        })
                    .show();
            return true;
        });

        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                applyFilter();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        showSystem.setOnCheckedChangeListener((b, checked) -> applyFilter());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadApps(); // refresh, so new clones show up after installing
    }

    @Override
    public boolean onCreateOptionsMenu(android.view.Menu menu) {
        menu.add(0, MENU_CLONES, 0, R.string.my_clones)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(0, MENU_CRASHES, 0, R.string.crash_reports);
        menu.add(0, MENU_BACKUP, 1, R.string.backup_menu);
        menu.add(0, MENU_RESTORE, 2, R.string.restore_menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(android.view.Menu menu) {
        int n = CrashesActivity.count(this);
        menu.findItem(MENU_CRASHES).setTitle(n > 0
                ? getString(R.string.crash_reports_count, n) : getString(R.string.crash_reports));
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        if (item.getItemId() == MENU_CLONES) {
            startActivity(new Intent(this, ClonesActivity.class));
            return true;
        } else if (item.getItemId() == MENU_CRASHES) {
            startActivity(new Intent(this, CrashesActivity.class));
            return true;
        } else if (item.getItemId() == MENU_BACKUP) {
            backup.startBackup();
            return true;
        } else if (item.getItemId() == MENU_RESTORE) {
            backup.startRestore();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (!backup.onActivityResult(requestCode, resultCode, data)) {
            super.onActivityResult(requestCode, resultCode, data);
        }
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private void loadApps() {
        loading.setVisibility(View.VISIBLE);
        worker.execute(() -> {
            PackageManager pm = getPackageManager();
            List<AppEntry> apps = new ArrayList<>();
            for (ApplicationInfo info : pm.getInstalledApplications(0)) {
                if (info.packageName.equals(getPackageName())
                        || pm.getLaunchIntentForPackage(info.packageName) == null) {
                    continue;
                }
                boolean system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        && (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                AppEntry e = new AppEntry(info.packageName,
                        String.valueOf(info.loadLabel(pm)), system);
                e.icon = info.loadIcon(pm);
                apps.add(e);
            }
            Collections.sort(apps, (a, b) -> {
                int c = a.label.compareToIgnoreCase(b.label);
                return c != 0 ? c : a.pkg.compareTo(b.pkg);
            });
            Properties history = Storage.loadUsage(this);
            main.post(() -> {
                usage = history;
                all.clear();
                all.addAll(apps);
                loading.setVisibility(View.GONE);
                applyFilter();
            });
        });
    }

    private void applyFilter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<AppEntry> matched = new ArrayList<>();
        for (AppEntry e : all) {
            if (e.system && !showSystem.isChecked()) {
                continue;
            }
            if (q.isEmpty() || e.label.toLowerCase(Locale.ROOT).contains(q)
                    || e.pkg.contains(q)) {
                matched.add(e);
            }
        }
        shown.clear();
        suggested.clear();
        if (q.isEmpty()) {
            // No search: show the apps the user picks most, then the rest.
            for (AppEntry e : matched) {
                if (!e.clone && score(e.pkg) > 0) {
                    suggested.add(e);
                }
            }
            Collections.sort(suggested, (a, b) -> {
                int c = Integer.compare(score(b.pkg), score(a.pkg));
                return c != 0 ? c : a.label.compareToIgnoreCase(b.label);
            });
            matched.removeAll(suggested);
        }
        shown.addAll(suggested);
        shown.addAll(matched);
        adapter.notifyDataSetChanged();
    }

    /** Higher for apps picked often and recently; 0 if never picked. */
    private int score(String pkg) {
        int count = Storage.pickCount(usage, pkg);
        if (count == 0) {
            return 0;
        }
        long day = 24L * 60 * 60 * 1000;
        long age = System.currentTimeMillis() - Storage.lastPick(usage, pkg);
        int recent = age < 7 * day ? 6 : age < 30 * day ? 3 : 0;
        return count * 2 + recent;
    }

    private void open(AppEntry e) {
        Intent i = new Intent(this, CloneActivity.class);
        Matcher m = CLONE_PKG.matcher(e.pkg);
        if (!m.matches()) {
            Storage.recordPick(this, e.pkg);
        }
        if (m.matches()) {
            // Cloning a clone would nest names; update the clone from its
            // original instead (same number = same identity and data).
            String original = m.group(1);
            if (getPackageManager().getLaunchIntentForPackage(original) == null) {
                Toast.makeText(this, R.string.original_missing, Toast.LENGTH_LONG).show();
                return;
            }
            Toast.makeText(this, R.string.is_clone, Toast.LENGTH_SHORT).show();
            i.putExtra(CloneActivity.EXTRA_PACKAGE, original);
            i.putExtra(CloneActivity.EXTRA_NUMBER, Integer.parseInt(m.group(2)));
        } else {
            i.putExtra(CloneActivity.EXTRA_PACKAGE, e.pkg);
        }
        startActivity(i);
    }

    private final class AppAdapter extends BaseAdapter {
        private static final int TYPE_HEADER = 0;
        private static final int TYPE_APP = 1;

        /** Section titles show only when there are suggestions. */
        private boolean headers() {
            return !suggested.isEmpty();
        }

        @Override
        public int getCount() {
            return shown.size() + (headers() ? 2 : 0);
        }

        @Override
        public AppEntry getItem(int position) {
            return appAt(position);
        }

        /** The app at this row, or null for a section title. */
        AppEntry appAt(int position) {
            if (!headers()) {
                return shown.get(position);
            }
            if (position == 0 || position == suggested.size() + 1) {
                return null;
            }
            return shown.get(position < suggested.size() + 1
                    ? position - 1 : position - 2);
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return appAt(position) == null ? TYPE_HEADER : TYPE_APP;
        }

        @Override
        public boolean isEnabled(int position) {
            return appAt(position) != null;
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View view, ViewGroup parent) {
            AppEntry e = appAt(position);
            if (e == null) {
                if (view == null) {
                    view = LayoutInflater.from(parent.getContext())
                            .inflate(R.layout.item_header, parent, false);
                }
                ((TextView) view).setText(position == 0
                        ? R.string.suggested_for_you : R.string.all_apps);
                return view;
            }
            if (view == null) {
                view = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_app, parent, false);
            }
            ((ImageView) view.findViewById(R.id.icon)).setImageDrawable(e.icon);
            ((TextView) view.findViewById(R.id.label)).setText(e.label);
            ((TextView) view.findViewById(R.id.pkg)).setText(e.pkg);
            view.findViewById(R.id.badge).setVisibility(e.clone ? View.VISIBLE : View.GONE);
            return view;
        }
    }
}
