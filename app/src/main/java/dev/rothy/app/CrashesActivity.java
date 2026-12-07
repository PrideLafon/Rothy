package dev.rothy.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;

/** Lists crash reports sent by clones, newest first. */
public class CrashesActivity extends Activity {
    private static final String ISSUES =
            "https://github.com/PrideLafon/Rothy/issues/new?template=app-compatibility.yml";
    /** GitHub rejects very long URLs, so only the start of a report is sent. */
    private static final int URL_LOG_CHARS = 5000;

    private final List<File> reports = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private TextView empty;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.crash_reports);
        ListView list = new ListView(this);
        empty = new TextView(this);
        empty.setText(R.string.no_crashes);
        empty.setPadding(48, 48, 48, 48);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_2,
                android.R.id.text1, new ArrayList<>()) {
            @Override
            public android.view.View getView(int pos, android.view.View v,
                    android.view.ViewGroup parent) {
                android.view.View row = super.getView(pos, v, parent);
                File f = reports.get(pos);
                ((TextView) row.findViewById(android.R.id.text1)).setText(packageOf(f));
                ((TextView) row.findViewById(android.R.id.text2)).setText(
                        DateUtils.getRelativeTimeSpanString(f.lastModified()));
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setEmptyView(empty);
        list.setOnItemClickListener((p, v, pos, id) -> show(reports.get(pos)));
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setFitsSystemWindows(true);
        root.addView(list);
        root.addView(empty);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, R.string.clear_all);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == 1) {
            for (File f : reports) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
            reload();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /** Number of stored reports. */
    static int count(android.content.Context ctx) {
        File[] files = CrashReportProvider.dir(ctx).listFiles();
        return files == null ? 0 : files.length;
    }

    private void reload() {
        reports.clear();
        File[] files = CrashReportProvider.dir(this).listFiles();
        if (files != null) {
            reports.addAll(Arrays.asList(files));
            reports.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        }
        adapter.clear();
        for (File f : reports) {
            adapter.add(f.getName());
        }
    }

    /** "com.app.clone2-1700000000000.txt" -> "com.app.clone2". */
    private static String packageOf(File f) {
        String n = f.getName();
        int dash = n.lastIndexOf('-');
        return dash > 0 ? n.substring(0, dash) : n;
    }

    private void show(File f) {
        String text;
        try {
            text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextIsSelectable(true);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextSize(11);
        tv.setPadding(40, 24, 40, 24);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(packageOf(f))
                .setView(scroll)
                .setPositiveButton(R.string.report_github, (d, w) -> reportOnGitHub(f, text))
                .setNeutralButton(R.string.share, (d, w) -> share(text))
                .setNegativeButton(R.string.copy, (d, w) -> copy(text))
                .show();
    }

    private void copy(String text) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        cm.setPrimaryClip(ClipData.newPlainText("Rothy crash report", text));
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
    }

    private void share(String text) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(send, getString(R.string.share)));
    }

    /** Opens a pre-filled compatibility issue in the browser. */
    private void reportOnGitHub(File f, String text) {
        String clone = packageOf(f);
        Matcher m = MainActivity.CLONE_PKG.matcher(clone);
        String original = m.matches() ? m.group(1) : clone;
        String log = text.length() > URL_LOG_CHARS ? text.substring(0, URL_LOG_CHARS) : text;
        try {
            String url = ISSUES
                    + "&title=" + enc(original + " crashes as a clone")
                    + "&app=" + enc(original)
                    + "&log=" + enc(log);
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException e) {
            copy(text);
        }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
