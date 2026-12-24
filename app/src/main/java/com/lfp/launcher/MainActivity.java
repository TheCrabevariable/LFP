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
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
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
 * LFP Launcher v2 - configurable, low-RAM home screen.
 *
 * - Framework-only Java (no AndroidX/Material/Compose)
 * - Single Activity, no background services
 * - List and Grid layouts, wallpaper visible with adjustable dim scrim
 * - Settings menu with presets, icons, theme, text size, clock, favorites, hide apps
 * - Lazy icon loading/caching, in-memory search
 */
public class MainActivity extends Activity {

    private static final String PREFS = "lfp_prefs";

    // Settings keys
    private static final String K_LAYOUT = "layout";          // "list" or "grid"
    private static final String K_THEME = "theme";            // "dark", "black", "light"
    private static final String K_DIM = "dim";                // 0, 64, 128, 192
    private static final String K_ICONS = "show_icons";
    private static final String K_CLOCK = "show_clock";
    private static final String K_FAVORITES = "show_favorites";
    private static final String K_TEXT_SIZE = "text_size";    // 0 small, 1 medium, 2 large
    private static final String K_COLUMNS = "grid_columns";   // 3, 4, 5
    private static final String K_DRAWER_MODE = "drawer_mode"; // wallpaper-only home, swipe up for apps
    private static final String K_FAVORITES_SET = "favorites";
    private static final String K_HIDDEN_SET = "hidden";

    private final ArrayList<AppEntry> allApps = new ArrayList<AppEntry>();
    private final ArrayList<Row> listRows = new ArrayList<Row>();
    private final ArrayList<AppEntry> filteredApps = new ArrayList<AppEntry>();
    private final ArrayList<AppEntry> favoriteApps = new ArrayList<AppEntry>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private PackageManager pm;

    private FrameLayout root;
    private View scrim;
    private LinearLayout content;
    private TextView handleView;
    private TextView clockView;
    private TextView dateView;
    private TextView settingsButton;
    private TextView hideButton;
    private boolean drawerVisible = true;
    private float touchStartX;
    private float touchStartY;
    private EditText searchView;
    private TextView emptyView;
    private ListView listView;
    private LinearLayout gridContainer;
    private HorizontalScrollView favoritesStrip;
    private LinearLayout favoritesRow;
    private GridView gridView;

    private RowAdapter rowAdapter;
    private GridAppAdapter gridAdapter;
    private FavoriteStripAdapter favoriteStripAdapter;

    private String query = "";
    private boolean loadStarted = false;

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

        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER,
                WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setBackgroundDrawable(null);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.TRANSPARENT);
        scrim = new View(this);
        root.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
        buildContent();
        drawerVisible = !getBool(K_DRAWER_MODE, true);
        applyAppearance();
        registerPackageReceiver();
        loadAppsAsync();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (getBool(K_DRAWER_MODE, true)) drawerVisible = false;
        if (searchView != null) searchView.setText("");
        hideKeyboard();
        updateDrawerVisibility();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(clockTick);
        if (getBool(K_CLOCK, true)) handler.post(clockTick);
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
        if (getBool(K_DRAWER_MODE, true) && drawerVisible) {
            hideDrawer();
            return;
        }
        if (searchView != null && searchView.getText().length() > 0) {
            searchView.setText("");
            return;
        }
        if (query.length() > 0) return;
        // Home screen: stay on home.
    }

    // ------------------------------------------------------------------ UI

    private void buildContent() {
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Color.TRANSPARENT);
        root.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        int padH = dp(16);

        // Header: clock/date + settings button
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(padH, dp(18), dp(10), dp(6));

        LinearLayout clockCol = new LinearLayout(this);
        clockCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clockLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(clockCol, clockLp);

        clockView = new TextView(this);
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        clockCol.addView(clockView);

        dateView = new TextView(this);
        dateView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        clockCol.addView(dateView);

        settingsButton = new TextView(this);
        settingsButton.setText("⋮");
        settingsButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        settingsButton.setPadding(dp(14), dp(4), dp(14), dp(4));
        settingsButton.setOnClickListener(v -> showSettings());
        header.addView(settingsButton);

        hideButton = new TextView(this);
        hideButton.setText("▾");
        hideButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        hideButton.setPadding(dp(6), dp(4), dp(10), dp(4));
        hideButton.setOnClickListener(v -> hideDrawer());
        header.addView(hideButton);

        content.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Search
        searchView = new EditText(this);
        searchView.setHint(R.string.search_hint);
        searchView.setSingleLine(true);
        searchView.setPadding(dp(14), dp(10), dp(14), dp(10));
        searchView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.setMargins(padH, dp(4), padH, dp(8));
        content.addView(searchView, searchLp);

        searchView.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s == null ? "" : s.toString().trim().toLowerCase(Locale.getDefault());
                rebuildRows();
            }
        });

        // List view
        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setCacheColorHint(Color.TRANSPARENT);
        listView.setBackgroundColor(Color.TRANSPARENT);
        listView.setPadding(0, dp(4), 0, dp(8));
        listView.setClipToPadding(false);
        listView.setFastScrollEnabled(false);
        listView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        rowAdapter = new RowAdapter();
        listView.setAdapter(rowAdapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            Row row = rowAdapter.getItem(position);
            if (row != null && row.app != null) launchApp(row.app);
        });
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            Row row = rowAdapter.getItem(position);
            if (row != null && row.app != null) {
                showAppMenu(row.app);
                return true;
            }
            return false;
        });
        listView.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView v, int scrollState) {
                if (scrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE) hideKeyboard();
            }

            @Override
            public void onScroll(AbsListView v, int first, int count, int total) {
            }
        });
        content.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Grid container (favorites strip + all apps grid)
        gridContainer = new LinearLayout(this);
        gridContainer.setOrientation(LinearLayout.VERTICAL);
        gridContainer.setBackgroundColor(Color.TRANSPARENT);

        favoritesStrip = new HorizontalScrollView(this);
        favoritesStrip.setHorizontalScrollBarEnabled(false);
        favoritesRow = new LinearLayout(this);
        favoritesRow.setOrientation(LinearLayout.HORIZONTAL);
        favoritesStrip.addView(favoritesRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        gridContainer.addView(favoritesStrip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        favoriteStripAdapter = new FavoriteStripAdapter();

        gridView = new GridView(this);
        gridView.setBackgroundColor(Color.TRANSPARENT);
        gridView.setCacheColorHint(Color.TRANSPARENT);
        gridView.setHorizontalSpacing(0);
        gridView.setVerticalSpacing(dp(6));
        gridView.setPadding(0, dp(4), 0, dp(12));
        gridView.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        gridAdapter = new GridAppAdapter();
        gridView.setAdapter(gridAdapter);
        gridView.setOnItemClickListener((parent, view, position, id) -> {
            AppEntry app = gridAdapter.getItem(position);
            if (app != null) launchApp(app);
        });
        gridView.setOnItemLongClickListener((parent, view, position, id) -> {
            AppEntry app = gridAdapter.getItem(position);
            if (app != null) {
                showAppMenu(app);
                return true;
            }
            return false;
        });
        gridContainer.addView(gridView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        content.addView(gridContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        emptyView = new TextView(this);
        emptyView.setText(R.string.no_results);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(0, dp(24), 0, dp(24));
        emptyView.setVisibility(View.GONE);
        content.addView(emptyView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Long-press on empty background opens settings
        content.setOnLongClickListener(v -> {
            showSettings();
            return true;
        });
        // Clicking empty background clears search
        content.setOnClickListener(v -> {
            if (query.length() > 0) searchView.setText("");
        });

        // Bottom handle: tap or swipe up from bottom to open the app drawer
        handleView = new TextView(this);
        handleView.setText("▲");
        handleView.setGravity(Gravity.CENTER);
        handleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        handleView.setBackgroundColor(Color.argb(90, 0, 0, 0));
        handleView.setPadding(0, dp(8), 0, dp(14));
        handleView.setOnClickListener(v -> showDrawer());
        handleView.setOnTouchListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                touchStartY = event.getY();
            } else if (event.getAction() == android.view.MotionEvent.ACTION_UP) {
                if (touchStartY - event.getY() > dp(20)) {
                    showDrawer();
                    return true;
                }
            }
            return false;
        });
        FrameLayout.LayoutParams handleLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        root.addView(handleView, handleLp);

        root.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    touchStartX = event.getX();
                    touchStartY = event.getY();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                    if (getBool(K_DRAWER_MODE, true) && !drawerVisible) {
                        float dy = touchStartY - event.getY();
                        boolean fromBottom = touchStartY > root.getHeight() - dp(160);
                        if (fromBottom && dy > dp(35)) showDrawer();
                    } else if (getBool(K_DRAWER_MODE, true) && drawerVisible) {
                        float dy = event.getY() - touchStartY;
                        boolean atTopOfList = (listView.getFirstVisiblePosition() == 0 && gridView.getFirstVisiblePosition() == 0);
                        if (dy > dp(70) && atTopOfList && Math.abs(event.getX() - touchStartX) < dp(80)) {
                            hideDrawer();
                        }
                    }
                    break;
            }
            return false; // never consume; ListView/GridView scrolling still works
        });
    }

    private void showDrawer() {
        if (!getBool(K_DRAWER_MODE, true)) return;
        drawerVisible = true;
        updateDrawerVisibility();
    }

    private void hideDrawer() {
        if (!getBool(K_DRAWER_MODE, true)) return;
        drawerVisible = false;
        if (searchView != null) searchView.setText("");
        hideKeyboard();
        updateDrawerVisibility();
    }

    private void updateDrawerVisibility() {
        boolean drawerMode = getBool(K_DRAWER_MODE, true);
        boolean showContent = !drawerMode || drawerVisible;
        content.setVisibility(showContent ? View.VISIBLE : View.GONE);
        scrim.setVisibility(showContent ? View.VISIBLE : View.GONE);
        handleView.setVisibility(drawerMode && !drawerVisible ? View.VISIBLE : View.GONE);
        hideButton.setVisibility(drawerMode ? View.VISIBLE : View.GONE);
        if (showContent && getBool(K_CLOCK, true)) {
            handler.removeCallbacks(clockTick);
            handler.post(clockTick);
        } else {
            handler.removeCallbacks(clockTick);
        }
    }

    private void applyAppearance() {
        boolean black = "black".equals(prefs.getString(K_THEME, "dark"));
        boolean light = "light".equals(prefs.getString(K_THEME, "dark"));
        int dim = getInt(K_DIM, 128); // default 50% dim so wallpaper shows but text is readable

        int scrimColor;
        if (light) scrimColor = Color.argb(dim, 255, 255, 255);
        else if (black) scrimColor = Color.argb(dim, 0, 0, 0);
        else scrimColor = Color.argb(dim, 16, 18, 22);

        scrim.setBackgroundColor(scrimColor);

        int textColor = light ? Color.rgb(20, 20, 20) : (black ? Color.rgb(255, 255, 255) : Color.rgb(230, 230, 230));
        int mutedColor = light ? Color.rgb(80, 80, 80) : Color.rgb(154, 160, 166);
        int accentColor = light ? Color.rgb(30, 90, 190) : Color.rgb(127, 179, 255);
        int searchBg = light ? Color.argb(200, 255, 255, 255) : Color.argb(170, 24, 28, 34);

        clockView.setTextColor(textColor);
        dateView.setTextColor(mutedColor);
        settingsButton.setTextColor(mutedColor);
        hideButton.setTextColor(mutedColor);
        handleView.setTextColor(light ? Color.rgb(60, 60, 60) : Color.rgb(230, 230, 230));
        searchView.setTextColor(textColor);
        searchView.setHintTextColor(mutedColor);
        searchView.setBackgroundColor(searchBg);
        emptyView.setTextColor(mutedColor);

        int sp = 14 + getInt(K_TEXT_SIZE, 1) * 2; // 14 / 16 / 18
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30 + getInt(K_TEXT_SIZE, 1) * 2);
        dateView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        searchView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14 + getInt(K_TEXT_SIZE, 1));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);

        boolean showClock = getBool(K_CLOCK, true);
        clockView.setVisibility(showClock ? View.VISIBLE : View.GONE);
        dateView.setVisibility(showClock ? View.VISIBLE : View.GONE);
        handler.removeCallbacks(clockTick);
        if (showClock) handler.post(clockTick);
        else updateClock();

        boolean isGrid = "grid".equals(prefs.getString(K_LAYOUT, "list"));
        listView.setVisibility(isGrid ? View.GONE : View.VISIBLE);
        gridContainer.setVisibility(isGrid ? View.VISIBLE : View.GONE);
        gridView.setNumColumns(getInt(K_COLUMNS, 4));

        rowAdapter.notifyDataSetChanged();
        gridAdapter.notifyDataSetChanged();
        favoriteStripAdapter.populate(favoritesRow);
        rebuildRows();
        updateDrawerVisibility();
    }

    private void updateClock() {
        if (clockView == null || dateView == null) return;
        java.util.Date now = new java.util.Date();
        clockView.setText(android.text.format.DateFormat.getTimeFormat(this).format(now));
        dateView.setText(new java.text.SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(now));
    }

    // ------------------------------------------------------------------ Data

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
        if (loadStarted) return;
        loadStarted = true;
        new Thread(() -> {
            final ArrayList<AppEntry> loaded = queryLaunchableApps();
            handler.post(() -> {
                allApps.clear();
                allApps.addAll(loaded);
                loadStarted = false;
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
            if (pkg == null || cls == null || self.equals(pkg)) continue;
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
            result.add(entry);
        }

        Collections.sort(result, (a, b) -> {
            int c = a.labelLower.compareTo(b.labelLower);
            return c != 0 ? c : a.packageName.compareTo(b.packageName);
        });
        return result;
    }

    private void rebuildRows() {
        Set<String> favs = getSet(K_FAVORITES_SET);
        Set<String> hidden = getSet(K_HIDDEN_SET);
        boolean showFavSection = getBool(K_FAVORITES, true) && query.length() == 0;
        String q = query;

        filteredApps.clear();
        favoriteApps.clear();
        for (AppEntry app : allApps) {
            if (hidden.contains(app.componentKey)) continue;
            boolean matches = q.length() == 0
                    || app.labelLower.contains(q)
                    || app.packageName.toLowerCase(Locale.getDefault()).contains(q);
            if (matches) filteredApps.add(app);
            if (showFavSection && favs.contains(app.componentKey)) favoriteApps.add(app);
        }

        listRows.clear();
        if ("grid".equals(prefs.getString(K_LAYOUT, "list"))) {
            favoritesStrip.setVisibility(showFavSection && !favoriteApps.isEmpty() ? View.VISIBLE : View.GONE);
            favoriteStripAdapter.populate(favoritesRow);
            gridAdapter.notifyDataSetChanged();
        } else {
            if (showFavSection && !favoriteApps.isEmpty()) {
                listRows.add(Row.header(getString(R.string.favorites)));
                for (AppEntry app : favoriteApps) listRows.add(Row.app(app, true));
            }
            listRows.add(Row.header(getString(R.string.all_apps)));
            for (AppEntry app : filteredApps) {
                listRows.add(Row.app(app, favs.contains(app.componentKey)));
            }
            rowAdapter.notifyDataSetChanged();
        }

        boolean empty = filteredApps.isEmpty() && q.length() > 0;
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(empty || "grid".equals(prefs.getString(K_LAYOUT, "list")) ? View.GONE : View.VISIBLE);
        gridContainer.setVisibility(empty || !"grid".equals(prefs.getString(K_LAYOUT, "list")) ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------------ Actions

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
        final boolean fav = getSet(K_FAVORITES_SET).contains(app.componentKey);
        final String[] arr = {
                getString(R.string.open),
                fav ? getString(R.string.remove_favorite) : getString(R.string.add_favorite),
                getString(R.string.app_info),
                getString(R.string.uninstall),
                "Hide app"
        };
        new AlertDialog.Builder(this)
                .setTitle(app.label)
                .setItems(arr, (dialog, which) -> {
                    switch (which) {
                        case 0: launchApp(app); break;
                        case 1:
                            setInSet(K_FAVORITES_SET, app.componentKey, !fav);
                            rebuildRows();
                            break;
                        case 2: openAppInfo(app.packageName); break;
                        case 3: uninstallApp(app.packageName); break;
                        case 4:
                            setInSet(K_HIDDEN_SET, app.componentKey, true);
                            setInSet(K_FAVORITES_SET, app.componentKey, false);
                            rebuildRows();
                            break;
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

    // ------------------------------------------------------------------ Settings

    private void showSettings() {
        final String[] items = {
                "Home mode: " + (getBool(K_DRAWER_MODE, true) ? "Wallpaper only (swipe up)" : "Always show apps"),
                "Layout: " + ("grid".equals(prefs.getString(K_LAYOUT, "list")) ? "Grid" : "List"),
                "Wallpaper dim: " + dimLabel(getInt(K_DIM, 128)),
                "Theme: " + themeLabel(),
                "Icons: " + (iconsOn() ? "On" : "Off"),
                "Text size: " + sizeLabel(),
                "Grid columns: " + getInt(K_COLUMNS, 4),
                "Clock: " + (getBool(K_CLOCK, true) ? "On" : "Off"),
                "Favorites: " + (getBool(K_FAVORITES, true) ? "On" : "Off"),
                "Hidden apps (" + getSet(K_HIDDEN_SET).size() + ")...",
                "Presets...",
                "Restore stock launcher"
        };
        new AlertDialog.Builder(this)
                .setTitle("LFP Settings")
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            putBool(K_DRAWER_MODE, !getBool(K_DRAWER_MODE, true));
                            drawerVisible = true;
                            applyAppearance();
                            break;
                        case 1: chooseLayout(); break;
                        case 2: chooseDim(); break;
                        case 3: chooseTheme(); break;
                        case 4: chooseIcons(); break;
                        case 5: chooseTextSize(); break;
                        case 6: chooseColumns(); break;
                        case 7:
                            putBool(K_CLOCK, !getBool(K_CLOCK, true));
                            applyAppearance();
                            break;
                        case 8:
                            putBool(K_FAVORITES, !getBool(K_FAVORITES, true));
                            applyAppearance();
                            break;
                        case 9: chooseHiddenApps(); break;
                        case 10: choosePreset(); break;
                        case 11: showRestoreInfo(); break;
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void chooseLayout() {
        final String[] opts = {"List (lightest)", "Grid (icon home)"};
        int cur = "grid".equals(prefs.getString(K_LAYOUT, "list")) ? 1 : 0;
        singleChoice("Layout", opts, cur, idx -> {
            prefs.edit().putString(K_LAYOUT, idx == 1 ? "grid" : "list").apply();
            if (idx == 1) putBool(K_ICONS, true); // grid needs icons
            applyAppearance();
        });
    }

    private void chooseDim() {
        final String[] opts = {"None (pure wallpaper)", "25%", "50% (default)", "75% (high contrast)"};
        final int[] vals = {0, 64, 128, 192};
        int cur = 0;
        for (int i = 0; i < vals.length; i++) if (vals[i] == getInt(K_DIM, 128)) cur = i;
        singleChoice("Wallpaper dim", opts, cur, idx -> {
            putInt(K_DIM, vals[idx]);
            applyAppearance();
        });
    }

    private void chooseTheme() {
        final String[] opts = {"Dark", "Pure black (OLED)", "Light"};
        final String[] vals = {"dark", "black", "light"};
        int cur = 0;
        for (int i = 0; i < vals.length; i++) if (vals[i].equals(prefs.getString(K_THEME, "dark"))) cur = i;
        singleChoice("Theme", opts, cur, idx -> {
            prefs.edit().putString(K_THEME, vals[idx]).apply();
            applyAppearance();
        });
    }

    private void chooseIcons() {
        final String[] opts = {"Off (lightest)", "On (cached)"};
        singleChoice("App icons", opts, iconsOn() ? 1 : 0, idx -> {
            putBool(K_ICONS, idx == 1);
            applyAppearance();
        });
    }

    private void chooseTextSize() {
        final String[] opts = {"Small", "Medium", "Large"};
        singleChoice("Text size", opts, getInt(K_TEXT_SIZE, 1), idx -> {
            putInt(K_TEXT_SIZE, idx);
            applyAppearance();
        });
    }

    private void chooseColumns() {
        final String[] opts = {"3 columns", "4 columns", "5 columns"};
        final int[] vals = {3, 4, 5};
        int cols = getInt(K_COLUMNS, 4);
        int cur = (cols == 3) ? 0 : (cols == 5 ? 2 : 1);
        singleChoice("Grid columns", opts, cur, idx -> {
            putInt(K_COLUMNS, vals[idx]);
            applyAppearance();
        });
    }

    private void chooseHiddenApps() {
        if (allApps.isEmpty()) return;
        final ArrayList<AppEntry> apps = allApps;
        final boolean[] checked = new boolean[apps.size()];
        Set<String> hidden = getSet(K_HIDDEN_SET);
        for (int i = 0; i < apps.size(); i++) checked[i] = hidden.contains(apps.get(i).componentKey);
        String[] labels = new String[apps.size()];
        for (int i = 0; i < apps.size(); i++) labels[i] = apps.get(i).label;

        new AlertDialog.Builder(this)
                .setTitle("Hide apps (uncheck to show)")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Save", (d, w) -> {
                    Set<String> next = new HashSet<String>();
                    Set<String> favs = getSet(K_FAVORITES_SET);
                    for (int i = 0; i < apps.size(); i++) {
                        if (checked[i]) {
                            next.add(apps.get(i).componentKey);
                            favs.remove(apps.get(i).componentKey);
                        }
                    }
                    prefs.edit().putStringSet(K_HIDDEN_SET, next)
                            .putStringSet(K_FAVORITES_SET, favs).apply();
                    rebuildRows();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void choosePreset() {
        final String[] opts = {
                "Wallpaper only (swipe up for apps)",
                "Ultra-minimal (text list, no clock/icons)",
                "Balanced (list + clock + favorites)",
                "Grid home (wallpaper + icons)"
        };
        singleChoice("Presets", opts, -1, idx -> {
            SharedPreferences.Editor e = prefs.edit();
            if (idx == 0) {
                e.putBoolean(K_DRAWER_MODE, true);
                e.putString(K_LAYOUT, "grid");
                e.putBoolean(K_ICONS, true);
                e.putBoolean(K_CLOCK, true);
                e.putBoolean(K_FAVORITES, true);
                e.putInt(K_DIM, 128);
                e.putInt(K_TEXT_SIZE, 1);
                drawerVisible = false;
            } else {
                e.putBoolean(K_DRAWER_MODE, false);
                drawerVisible = true;
                if (idx == 1) {
                    e.putString(K_LAYOUT, "list");
                    e.putBoolean(K_ICONS, false);
                    e.putBoolean(K_CLOCK, false);
                    e.putBoolean(K_FAVORITES, false);
                    e.putInt(K_DIM, 192);
                    e.putInt(K_TEXT_SIZE, 0);
                } else if (idx == 2) {
                    e.putString(K_LAYOUT, "list");
                    e.putBoolean(K_ICONS, false);
                    e.putBoolean(K_CLOCK, true);
                    e.putBoolean(K_FAVORITES, true);
                    e.putInt(K_DIM, 128);
                    e.putInt(K_TEXT_SIZE, 1);
                } else {
                    e.putString(K_LAYOUT, "grid");
                    e.putBoolean(K_ICONS, true);
                    e.putBoolean(K_CLOCK, true);
                    e.putBoolean(K_FAVORITES, true);
                    e.putInt(K_COLUMNS, 4);
                    e.putInt(K_DIM, 128);
                    e.putInt(K_TEXT_SIZE, 1);
                }
            }
            e.apply();
            applyAppearance();
        });
    }

    private void showRestoreInfo() {
        new AlertDialog.Builder(this)
                .setTitle("Restore stock launcher")
                .setMessage("From your PC run:\n\n"
                        + "adb shell cmd package set-home-activity com.android.launcher3\n\n"
                        + "To remove LFP entirely:\n"
                        + "adb uninstall com.lfp.launcher")
                .setPositiveButton("OK", null)
                .show();
    }

    private interface ChoiceCallback {
        void onChoose(int index);
    }

    private void singleChoice(String title, String[] opts, int checked, final ChoiceCallback cb) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(opts, checked, (dialog, which) -> {
                    dialog.dismiss();
                    cb.onChoose(which);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String dimLabel(int dim) {
        switch (dim) {
            case 0: return "None";
            case 64: return "25%";
            case 192: return "75%";
            default: return "50%";
        }
    }

    private String themeLabel() {
        String t = prefs.getString(K_THEME, "dark");
        if ("black".equals(t)) return "Pure black";
        if ("light".equals(t)) return "Light";
        return "Dark";
    }

    private String sizeLabel() {
        int s = getInt(K_TEXT_SIZE, 1);
        return s == 0 ? "Small" : (s == 2 ? "Large" : "Medium");
    }

    private boolean iconsOn() {
        return getBool(K_ICONS, false);
    }

    private boolean getBool(String key, boolean def) {
        return prefs.getBoolean(key, def);
    }

    private void putBool(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
    }

    private int getInt(String key, int def) {
        return prefs.getInt(key, def);
    }

    private void putInt(String key, int value) {
        prefs.edit().putInt(key, value).apply();
    }

    private Set<String> getSet(String key) {
        return new HashSet<String>(prefs.getStringSet(key, Collections.<String>emptySet()));
    }

    private void setInSet(String key, String value, boolean add) {
        Set<String> s = getSet(key);
        if (add) s.add(value); else s.remove(value);
        prefs.edit().putStringSet(key, s).apply();
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            View focus = getCurrentFocus();
            if (imm != null && focus != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int textColor() {
        String t = prefs.getString(K_THEME, "dark");
        if ("light".equals(t)) return Color.rgb(20, 20, 20);
        if ("black".equals(t)) return Color.rgb(255, 255, 255);
        return Color.rgb(230, 230, 230);
    }

    private int accentColor() {
        if ("light".equals(prefs.getString(K_THEME, "dark"))) return Color.rgb(30, 90, 190);
        return Color.rgb(127, 179, 255);
    }

    private int cardColor() {
        if ("light".equals(prefs.getString(K_THEME, "dark"))) return Color.argb(60, 255, 255, 255);
        return Color.argb(60, 0, 0, 0);
    }

    private Drawable loadIcon(AppEntry app) {
        if (app.icon == null) {
            try {
                app.icon = pm.getActivityIcon(new android.content.ComponentName(app.packageName, app.className));
            } catch (Exception e) {
                try {
                    app.icon = pm.getApplicationIcon(app.packageName);
                } catch (Exception ignored) {
                    app.icon = null;
                }
            }
        }
        return app.icon;
    }

    // ------------------------------------------------------------------ Model

    static class AppEntry {
        String label;
        String labelLower;
        String packageName;
        String className;
        String componentKey;
        Drawable icon;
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

    // ------------------------------------------------------------------ List adapter

    private class RowAdapter extends BaseAdapter {
        @Override public int getCount() { return listRows.size(); }
        @Override public Row getItem(int pos) {
            return (pos < 0 || pos >= listRows.size()) ? null : listRows.get(pos);
        }
        @Override public long getItemId(int pos) { return pos; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int pos) {
            Row r = getItem(pos);
            return r == null ? 0 : r.type;
        }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            Row row = getItem(pos);
            if (row == null) return new View(MainActivity.this);
            if (row.type == Row.TYPE_HEADER) return getHeaderView(row, convertView);
            return getAppView(row, convertView);
        }

        private View getHeaderView(Row row, View convertView) {
            TextView tv;
            if (convertView instanceof TextView && "header".equals(convertView.getTag())) {
                tv = (TextView) convertView;
            } else {
                tv = new TextView(MainActivity.this);
                tv.setTag("header");
                tv.setTextColor(accentColor());
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                tv.setLetterSpacing(0.08f);
                tv.setPadding(dp(16), dp(12), dp(16), dp(6));
            }
            tv.setText(row.header);
            return tv;
        }

        private View getAppView(Row row, View convertView) {
            ListHolder h;
            if (convertView != null && convertView.getTag() instanceof ListHolder) {
                h = (ListHolder) convertView.getTag();
            } else {
                LinearLayout layout = new LinearLayout(MainActivity.this);
                layout.setOrientation(LinearLayout.HORIZONTAL);
                layout.setGravity(Gravity.CENTER_VERTICAL);
                layout.setPadding(dp(16), dp(9), dp(16), dp(9));
                layout.setMinimumHeight(dp(50));
                layout.setBackgroundColor(cardColor());

                ImageView icon = new ImageView(MainActivity.this);
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(32), dp(32));
                iconLp.setMarginEnd(dp(12));
                layout.addView(icon, iconLp);

                TextView title = new TextView(MainActivity.this);
                title.setSingleLine(true);
                LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                layout.addView(title, titleLp);

                TextView star = new TextView(MainActivity.this);
                star.setText("★");
                star.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                star.setPadding(dp(8), 0, 0, 0);
                layout.addView(star);

                h = new ListHolder();
                h.root = layout;
                h.icon = icon;
                h.title = title;
                h.star = star;
                layout.setTag(h);
            }

            h.title.setText(row.app.label);
            h.title.setTextColor(textColor());
            h.title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14 + getInt(K_TEXT_SIZE, 1) * 2);
            h.star.setTextColor(accentColor());
            h.star.setVisibility(row.favorite ? View.VISIBLE : View.GONE);

            if (iconsOn()) {
                h.icon.setVisibility(View.VISIBLE);
                Drawable d = loadIcon(row.app);
                if (d != null) h.icon.setImageDrawable(d); else h.icon.setImageDrawable(null);
            } else {
                h.icon.setVisibility(View.GONE);
                h.icon.setImageDrawable(null);
            }
            return h.root;
        }
    }

    static class ListHolder {
        LinearLayout root;
        ImageView icon;
        TextView title;
        TextView star;
    }

    // ------------------------------------------------------------------ Grid adapters

    private class GridAppAdapter extends BaseAdapter {
        @Override public int getCount() { return filteredApps.size(); }
        @Override public AppEntry getItem(int pos) {
            return (pos < 0 || pos >= filteredApps.size()) ? null : filteredApps.get(pos);
        }
        @Override public long getItemId(int pos) { return pos; }
        @Override public boolean hasStableIds() { return false; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            GridHolder h;
            if (convertView != null && convertView.getTag() instanceof GridHolder) {
                h = (GridHolder) convertView.getTag();
            } else {
                LinearLayout cell = new LinearLayout(MainActivity.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(dp(4), dp(10), dp(4), dp(10));
                cell.setBackgroundColor(Color.TRANSPARENT);

                ImageView icon = new ImageView(MainActivity.this);
                cell.addView(icon, new LinearLayout.LayoutParams(dp(44), dp(44)));

                TextView title = new TextView(MainActivity.this);
                title.setGravity(Gravity.CENTER_HORIZONTAL);
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                cell.addView(title, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                cell.setMinimumHeight(dp(96));

                h = new GridHolder();
                h.root = cell;
                h.icon = icon;
                h.title = title;
                cell.setTag(h);
            }

            AppEntry app = getItem(pos);
            if (app == null) return h.root;
            h.title.setText(app.label);
            h.title.setTextColor(textColor());
            h.title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11 + getInt(K_TEXT_SIZE, 1));
            Drawable d = loadIcon(app);
            if (d != null) h.icon.setImageDrawable(d); else h.icon.setImageDrawable(null);
            return h.root;
        }
    }

    static class GridHolder {
        LinearLayout root;
        ImageView icon;
        TextView title;
    }

    private class FavoriteStripAdapter extends BaseAdapter {
        @Override public int getCount() { return favoriteApps.size(); }
        @Override public AppEntry getItem(int pos) {
            return (pos < 0 || pos >= favoriteApps.size()) ? null : favoriteApps.get(pos);
        }
        @Override public long getItemId(int pos) { return pos; }

        void populate(LinearLayout strip) {
            strip.removeAllViews();
            for (int i = 0; i < getCount(); i++) {
                final AppEntry app = getItem(i);
                LinearLayout cell = new LinearLayout(MainActivity.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(dp(8), dp(8), dp(8), dp(8));
                cell.setBackgroundColor(Color.TRANSPARENT);
                ImageView icon = new ImageView(MainActivity.this);
                cell.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));
                TextView title = new TextView(MainActivity.this);
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                title.setGravity(Gravity.CENTER_HORIZONTAL);
                title.setTextColor(textColor());
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                title.setText(app.label);
                cell.addView(title, new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));
                Drawable d = loadIcon(app);
                if (d != null) icon.setImageDrawable(d);
                cell.setOnClickListener(v -> launchApp(app));
                cell.setOnLongClickListener(v -> { showAppMenu(app); return true; });
                strip.addView(cell);
            }
        }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            return new View(MainActivity.this);
        }
    }

    private abstract static class SimpleTextWatcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
        @Override public void afterTextChanged(Editable s) { }
    }
}
