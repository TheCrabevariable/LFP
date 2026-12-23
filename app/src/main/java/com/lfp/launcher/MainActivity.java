package com.lfp.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * LFP Launcher - a minimal, low-RAM home screen.
 *
 * Performance choices:
 * - Framework-only (no AndroidX/Material)
 * - Single Activity, no services
 * - In-memory app list with cached labels/icons
 * - Simple ListView + BaseAdapter
 * - No animations, no blur, no widgets
 */
public class MainActivity extends Activity {

    private static final String PREFS = "lfp_prefs";
    private static final String KEY_FAVORITES = "favorites";
    private static final String KEY_SHOW_ICONS = "show_icons";

    private final ArrayList<AppEntry> allApps = new ArrayList<AppEntry>();
    private final ArrayList<Row> visibleRows = new ArrayList<Row>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private PackageManager pm;

    private TextView clockView;
    private TextView dateView;
    private EditText searchView;
    private TextView emptyView;
    private ListView listView;
    private RowAdapter adapter;

    private boolean showIcons = false; // default off for lowest RAM/overdraw
    private String query = "";

    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            loadAppsAsync();
        }
    };

    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            long now = System.currentTimeMillis();
            handler.postDelayed(this, 60000 - (now % 60000));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        pm = getPackageManager();
        showIcons = prefs.getBoolean(KEY_SHOW_ICONS, false);

        setContentView(buildUi());
        registerPackageReceiver();
        loadAppsAsync();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(clockTick);
        handler.post(clockTick);
        // Refresh in case apps changed while away.
        loadAppsAsync();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(clockTick);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(packageReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onBackPressed() {
        // Home screen: back should clear search, not leave launcher.
        if (searchView != null && searchView.getText().length() > 0) {
            searchView.setText("");
            return;
        }
        // Do nothing.
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColorCompat(R.color.bg));
        int padH = dp(16);
        int padV = dp(12);

        // Header: clock/date
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(padH, dp(20), padH, dp(8));

        clockView = new TextView(this);
        clockView.setTextColor(getColorCompat(R.color.text));
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        header.addView(clockView);

        dateView = new TextView(this);
        dateView.setTextColor(getColorCompat(R.color.muted));
        dateView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        header.addView(dateView);

        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Search
        searchView = new EditText(this);
        searchView.setHint(R.string.search_hint);
        searchView.setSingleLine(true);
        searchView.setTextColor(getColorCompat(R.color.text));
        searchView.setHintTextColor(getColorCompat(R.color.muted));
        searchView.setBackgroundColor(getColorCompat(R.color.bg2));
        searchView.setPadding(dp(14), dp(12), dp(14), dp(12));
        searchView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.setMargins(padH, dp(4), padH, dp(8));
        root.addView(searchView, searchLp);

        searchView.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s == null ? "" : s.toString().trim().toLowerCase(Locale.getDefault());
                rebuildRows();
            }
        });

        // List
        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setCacheColorHint(getColorCompat(R.color.bg));
        listView.setBackgroundColor(getColorCompat(R.color.bg));
        listView.setPadding(0, dp(4), 0, dp(8));
        listView.setClipToPadding(false);
        listView.setFastScrollEnabled(false);
        listView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        adapter = new RowAdapter();
        listView.setAdapter(adapter);

        listView.setOnItemClickListener((parent, view, position, id) -> {
            Row row = adapter.getItem(position);
            if (row != null && row.app != null) {
                launchApp(row.app);
            }
        });
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            Row row = adapter.getItem(position);
            if (row != null && row.app != null) {
                showAppMenu(row.app);
                return true;
            }
            return false;
        });
        listView.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (scrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE) {
                    hideKeyboard();
                }
            }

            @Override
            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
            }
        });

        root.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        emptyView = new TextView(this);
        emptyView.setText(R.string.no_results);
        emptyView.setTextColor(getColorCompat(R.color.muted));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(0, dp(30), 0, dp(30));
        emptyView.setVisibility(View.GONE);
        root.addView(emptyView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        updateClock();
        return root;
    }

    private void updateClock() {
        if (clockView == null || dateView == null) return;
        java.util.Date now = new java.util.Date();
        java.text.DateFormat timeFmt = DateFormat.getTimeFormat(this);
        java.text.DateFormat dateFmt = DateFormat.getDateFormat(this);
        clockView.setText(timeFmt.format(now));
        // Simple date: "Tue, 23 Dec"
        String day = new java.text.SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(now);
        dateView.setText(day);
    }

    private void registerPackageReceiver() {
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        try {
            registerReceiver(packageReceiver, f);
        } catch (Exception ignored) {
        }
    }

    private void loadAppsAsync() {
        new Thread(() -> {
            final ArrayList<AppEntry> loaded = queryLaunchableApps();
            handler.post(() -> {
                allApps.clear();
                allApps.addAll(loaded);
                rebuildRows();
            });
        }, "lfp-load-apps").start();
    }

    private ArrayList<AppEntry> queryLaunchableApps() {
        ArrayList<AppEntry> result = new ArrayList<AppEntry>();
        Intent intent = new Intent(Intent.ACTION_MAIN, null);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved;
        try {
            resolved = pm.queryIntentActivities(intent, 0);
        } catch (Exception e) {
            resolved = Collections.emptyList();
        }

        HashSet<String> seen = new HashSet<String>();
        String self = getPackageName();
        for (ResolveInfo ri : resolved) {
            if (ri == null || ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            String cls = ri.activityInfo.name;
            if (pkg == null || cls == null) continue;
            if (self.equals(pkg)) continue; // don't list ourselves
            String key = pkg + "/" + cls;
            if (!seen.add(key)) continue;

            String label;
            try {
                CharSequence l = ri.loadLabel(pm);
                label = (l == null) ? pkg : l.toString().trim();
            } catch (Exception e) {
                label = pkg;
            }
            if (label.length() == 0) label = pkg;

            AppEntry entry = new AppEntry();
            entry.label = label;
            entry.labelLower = label.toLowerCase(Locale.getDefault());
            entry.packageName = pkg;
            entry.className = cls;
            entry.componentKey = key;
            // Icons loaded lazily on bind if enabled.
            result.add(entry);
        }

        Collections.sort(result, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                int c = a.labelLower.compareTo(b.labelLower);
                if (c != 0) return c;
                return a.packageName.compareTo(b.packageName);
            }
        });
        return result;
    }

    private void rebuildRows() {
        Set<String> favs = getFavorites();
        visibleRows.clear();

        if (query.length() == 0) {
            // Favorites section
            ArrayList<AppEntry> favApps = new ArrayList<AppEntry>();
            for (AppEntry app : allApps) {
                if (favs.contains(app.componentKey)) {
                    favApps.add(app);
                }
            }
            if (!favApps.isEmpty()) {
                visibleRows.add(Row.header(getString(R.string.favorites)));
                for (AppEntry app : favApps) {
                    visibleRows.add(Row.app(app, true));
                }
            }
            // All apps
            visibleRows.add(Row.header(getString(R.string.all_apps)));
            for (AppEntry app : allApps) {
                visibleRows.add(Row.app(app, favs.contains(app.componentKey)));
            }
        } else {
            // Filtered flat list
            ArrayList<AppEntry> matches = new ArrayList<AppEntry>();
            for (AppEntry app : allApps) {
                if (app.labelLower.contains(query) || app.packageName.toLowerCase(Locale.getDefault()).contains(query)) {
                    matches.add(app);
                }
            }
            for (AppEntry app : matches) {
                visibleRows.add(Row.app(app, favs.contains(app.componentKey)));
            }
        }

        adapter.notifyDataSetChanged();
        boolean empty = visibleRows.isEmpty() || (visibleRows.size() == 1 && visibleRows.get(0).type == Row.TYPE_HEADER && query.length() > 0);
        // if searching and no app rows
        boolean hasAppRow = false;
        for (Row r : visibleRows) { if (r.type == Row.TYPE_APP) { hasAppRow = true; break; } }
        emptyView.setVisibility((!hasAppRow && query.length() > 0) ? View.VISIBLE : View.GONE);
        listView.setVisibility((!hasAppRow && query.length() > 0) ? View.GONE : View.VISIBLE);
    }

    private void launchApp(AppEntry app) {
        try {
            Intent launch = new Intent(Intent.ACTION_MAIN);
            launch.addCategory(Intent.CATEGORY_LAUNCHER);
            launch.setClassName(app.packageName, app.className);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Cannot open " + app.label, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Cannot open app", Toast.LENGTH_SHORT).show();
        }
    }

    private void showAppMenu(final AppEntry app) {
        final boolean fav = isFavorite(app.componentKey);
        ArrayList<String> items = new ArrayList<String>();
        items.add(getString(R.string.open));
        items.add(fav ? getString(R.string.remove_favorite) : getString(R.string.add_favorite));
        items.add(getString(R.string.app_info));
        items.add(getString(R.string.uninstall));

        final String[] arr = items.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(app.label)
                .setItems(arr, (dialog, which) -> {
                    String choice = arr[which];
                    if (choice.equals(getString(R.string.open))) {
                        launchApp(app);
                    } else if (choice.equals(getString(R.string.add_favorite))) {
                        setFavorite(app.componentKey, true);
                        rebuildRows();
                    } else if (choice.equals(getString(R.string.remove_favorite))) {
                        setFavorite(app.componentKey, false);
                        rebuildRows();
                    } else if (choice.equals(getString(R.string.app_info))) {
                        openAppInfo(app.packageName);
                    } else if (choice.equals(getString(R.string.uninstall))) {
                        uninstallApp(app.packageName);
                    }
                })
                .show();
    }

    private void openAppInfo(String packageName) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + packageName));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Cannot open app info", Toast.LENGTH_SHORT).show();
        }
    }

    private void uninstallApp(String packageName) {
        try {
            Intent i = new Intent(Intent.ACTION_DELETE);
            i.setData(Uri.parse("package:" + packageName));
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Cannot uninstall", Toast.LENGTH_SHORT).show();
        }
    }

    private Set<String> getFavorites() {
        // Use a copy so we can mutate safely.
        Set<String> stored = prefs.getStringSet(KEY_FAVORITES, Collections.emptySet());
        return new HashSet<String>(stored);
    }

    private boolean isFavorite(String componentKey) {
        return getFavorites().contains(componentKey);
    }

    private void setFavorite(String componentKey, boolean value) {
        Set<String> favs = getFavorites();
        if (value) favs.add(componentKey); else favs.remove(componentKey);
        prefs.edit().putStringSet(KEY_FAVORITES, favs).apply();
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            View focus = getCurrentFocus();
            if (imm != null && focus != null) {
                imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
    }

    private int dp(int value) {
        float d = getResources().getDisplayMetrics().density;
        return Math.round(value * d);
    }

    private int getColorCompat(int id) {
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            return getColor(id);
        } else {
            return getResources().getColor(id);
        }
    }

    // --- Data types ---

    static class AppEntry {
        String label;
        String labelLower;
        String packageName;
        String className;
        String componentKey;
        Drawable icon; // lazy
    }

    static class Row {
        static final int TYPE_HEADER = 0;
        static final int TYPE_APP = 1;

        int type;
        String header;
        AppEntry app;
        boolean favorite;

        static Row header(String text) {
            Row r = new Row();
            r.type = TYPE_HEADER;
            r.header = text;
            return r;
        }

        static Row app(AppEntry app, boolean favorite) {
            Row r = new Row();
            r.type = TYPE_APP;
            r.app = app;
            r.favorite = favorite;
            return r;
        }
    }

    // --- Adapter ---

    private class RowAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return visibleRows.size();
        }

        @Override
        public Row getItem(int position) {
            if (position < 0 || position >= visibleRows.size()) return null;
            return visibleRows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            Row r = getItem(position);
            return r == null ? TYPE_HEADER_TEXT : r.type;
        }

        private static final int TYPE_HEADER_TEXT = Row.TYPE_HEADER;

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Row row = getItem(position);
            if (row == null) return new View(MainActivity.this);
            if (row.type == Row.TYPE_HEADER) {
                return getHeaderView(row, convertView, parent);
            }
            return getAppView(row, convertView, parent);
        }

        private View getHeaderView(Row row, View convertView, ViewGroup parent) {
            TextView tv;
            if (convertView instanceof TextView && convertView.getTag() == "header") {
                tv = (TextView) convertView;
            } else {
                tv = new TextView(MainActivity.this);
                tv.setTag("header");
                tv.setTextColor(getColorCompat(R.color.accent));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                tv.setLetterSpacing(0.08f);
                tv.setPadding(dp(16), dp(14), dp(16), dp(6));
            }
            tv.setText(row.header);
            return tv;
        }

        private View getAppView(Row row, View convertView, ViewGroup parent) {
            ViewHolder h;
            if (convertView != null && convertView.getTag() instanceof ViewHolder) {
                h = (ViewHolder) convertView.getTag();
            } else {
                LinearLayout rowLayout = new LinearLayout(MainActivity.this);
                rowLayout.setOrientation(LinearLayout.HORIZONTAL);
                rowLayout.setGravity(Gravity.CENTER_VERTICAL);
                rowLayout.setPadding(dp(16), dp(10), dp(16), dp(10));
                rowLayout.setMinimumHeight(dp(52));

                ImageView icon = new ImageView(MainActivity.this);
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(32), dp(32));
                iconLp.setMarginEnd(dp(12));
                rowLayout.addView(icon, iconLp);

                LinearLayout textCol = new LinearLayout(MainActivity.this);
                textCol.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                rowLayout.addView(textCol, textLp);

                TextView title = new TextView(MainActivity.this);
                title.setTextColor(getColorCompat(R.color.text));
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                title.setSingleLine(true);
                textCol.addView(title);

                TextView sub = new TextView(MainActivity.this);
                sub.setTextColor(getColorCompat(R.color.muted));
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                sub.setSingleLine(true);
                sub.setVisibility(View.GONE);
                textCol.addView(sub);

                TextView star = new TextView(MainActivity.this);
                star.setText("★");
                star.setTextColor(getColorCompat(R.color.accent));
                star.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                star.setPadding(dp(8), 0, 0, 0);
                rowLayout.addView(star);

                h = new ViewHolder();
                h.root = rowLayout;
                h.icon = icon;
                h.title = title;
                h.sub = sub;
                h.star = star;
                rowLayout.setTag(h);
            }

            AppEntry app = row.app;
            h.title.setText(app.label);
            // Hide package subtitle by default to keep it clean; easy to enable.
            h.sub.setVisibility(View.GONE);

            if (showIcons) {
                h.icon.setVisibility(View.VISIBLE);
                if (app.icon == null) {
                    try {
                        app.icon = pm.getActivityIcon(new android.content.ComponentName(app.packageName, app.className));
                    } catch (Exception e) {
                        try { app.icon = pm.getApplicationIcon(app.packageName); } catch (Exception ignored) { app.icon = null; }
                    }
                }
                if (app.icon != null) {
                    h.icon.setImageDrawable(app.icon);
                } else {
                    h.icon.setImageDrawable(null);
                }
            } else {
                h.icon.setVisibility(View.GONE);
                h.icon.setImageDrawable(null);
            }

            h.star.setVisibility(row.favorite ? View.VISIBLE : View.GONE);
            return h.root;
        }
    }

    static class ViewHolder {
        LinearLayout root;
        ImageView icon;
        TextView title;
        TextView sub;
        TextView star;
    }

    // --- Utility ---

    private abstract static class SimpleTextWatcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
        @Override public void afterTextChanged(Editable s) { }
    }
}
