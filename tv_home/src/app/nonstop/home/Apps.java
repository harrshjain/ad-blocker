package app.nonstop.home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The apps on this TV, and which of them are in the main row. */
final class Apps {
    /** One app. Its name and its picture take a moment, so they come later. */
    static final class App {
        final ActivityInfo info;
        final String key;
        private final String category;
        volatile String name;
        volatile Bitmap picture;

        App(ActivityInfo info, String category) {
            this.info = info;
            this.key = new ComponentName(info.packageName, info.name).flattenToString();
            this.category = category;
        }

        boolean cameWithTheTv() {
            return (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        }

        Intent open() {
            return new Intent(Intent.ACTION_MAIN)
                    .addCategory(category)
                    .setComponent(ComponentName.unflattenFromString(key))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        }
    }

    static final int IN_MAIN_ROW = 6;

    private static final String MAIN_ROW = "main row";

    /**
     * The main row until you change it. The apps in one line show the same videos, so only the first one
     * that's on the TV gets in: YouTube without ads comes before the one with ads.
     */
    private static final String[][] USUAL = {
            {"in.startv.hotstar"},
            {"com.amazon.amazonvideo.livingroom", "com.amazon.amazonvideo.livingroom.nvidia"},
            {"com.netflix.ninja"},
            {"local.x90h.youtube.tv.experimental", "org.smarttube.stable", "org.smarttube.beta",
                    "com.google.android.youtube.tv"},
            {"com.sonyliv"},
            {"com.graymatrix.did"},
            {"com.disney.disneyplus"},
            {"com.spotify.tv.android"},
            {"com.apple.atve.sony.appletv", "com.apple.atve.androidtv.appletv"},
    };

    private final Context context;
    private final PackageManager packages;
    private final SharedPreferences settings;
    private final Map<String, App> known = new HashMap<>();

    Apps(Context context, SharedPreferences settings) {
        this.context = context;
        this.packages = context.getPackageManager();
        this.settings = settings;
    }

    /** All apps that can be opened, without this one. */
    List<App> all() {
        Map<String, App> found = new HashMap<>();
        List<App> all = new ArrayList<>();
        List<String> forTv = new ArrayList<>();
        for (ResolveInfo app : find(Intent.CATEGORY_LEANBACK_LAUNCHER)) {
            forTv.add(app.activityInfo.packageName);
            add(app.activityInfo, Intent.CATEGORY_LEANBACK_LAUNCHER, found, all);
        }
        // Apps for phones can be installed on a TV, too. The ones that came with it are not meant to be seen.
        for (ResolveInfo app : find(Intent.CATEGORY_LAUNCHER)) {
            boolean own = (app.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
            if (own && !forTv.contains(app.activityInfo.packageName)) {
                add(app.activityInfo, Intent.CATEGORY_LAUNCHER, found, all);
            }
        }
        known.clear();
        known.putAll(found);
        return all;
    }

    private List<ResolveInfo> find(String category) {
        return packages.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0);
    }

    private void add(ActivityInfo info, String category, Map<String, App> found, List<App> all) {
        if (info.packageName.equals(context.getPackageName())) {
            return;
        }
        App app = new App(info, category);
        App before = known.get(app.key);
        // Every update puts an app into another folder. It may have another name and another picture then.
        if (before != null && info.applicationInfo.sourceDir.equals(before.info.applicationInfo.sourceDir)) {
            app = before;
        }
        if (found.putIfAbsent(app.key, app) == null) {
            all.add(app);
        }
    }

    /** Takes the names from the apps' files, which takes a few milliseconds for each. */
    void loadName(App app) {
        if (app.name == null) {
            app.name = app.info.loadLabel(packages).toString();
        }
    }

    /** The six apps in the main row. */
    List<App> inMainRow(List<App> all) {
        List<App> row = new ArrayList<>();
        for (String key : settings.getString(MAIN_ROW, "").split("\n")) {
            for (App app : all) {
                if (app.key.equals(key)) {
                    row.add(app);
                }
            }
        }
        for (String[] choice : USUAL) {
            App app = firstOf(choice, all);
            if (app != null && row.size() < IN_MAIN_ROW && !row.contains(app)) {
                row.add(app);
            }
        }
        for (boolean cameWithTheTv : new boolean[] {false, true}) {
            for (App app : all) {
                if (app.cameWithTheTv() == cameWithTheTv && row.size() < IN_MAIN_ROW && !row.contains(app)) {
                    row.add(app);
                }
            }
        }
        return row;
    }

    private static App firstOf(String[] packageNames, List<App> apps) {
        for (String packageName : packageNames) {
            for (App app : apps) {
                if (app.info.packageName.equals(packageName)) {
                    return app;
                }
            }
        }
        return null;
    }

    void saveMainRow(List<String> keys) {
        settings.edit().putString(MAIN_ROW, String.join("\n", keys)).apply();
    }

    /** All others: first those that you've installed yourself, each in alphabetical order. */
    static List<App> others(List<App> all, List<App> inMainRow) {
        Set<String> shown = new HashSet<>();
        for (App app : inMainRow) {
            shown.add(app.info.packageName + " " + app.name);
        }
        List<App> others = new ArrayList<>();
        for (App app : all) {
            if (shown.add(app.info.packageName + " " + app.name)) { // a few apps have two entries that look the same
                others.add(app);
            }
        }
        others.sort((a, b) -> a.cameWithTheTv() != b.cameWithTheTv() ? (a.cameWithTheTv() ? 1 : -1)
                : a.name.compareToIgnoreCase(b.name));
        return others;
    }

    /** Opens the TV's list of inputs, or null if it has none. */
    Intent inputs() {
        Intent ask = new Intent("com.android.tv.action.VIEW_INPUTS");
        ActivityInfo best = null;
        for (ResolveInfo found : packages.queryIntentActivities(ask, PackageManager.MATCH_DEFAULT_ONLY)) {
            // Google's home page brings one along that's gone when that page is switched off.
            boolean fromHomePage = found.activityInfo.packageName.startsWith("com.google.android.");
            if (found.activityInfo.exported && (best == null || !fromHomePage)) {
                best = found.activityInfo;
            }
        }
        return best == null ? null : ask.setComponent(new ComponentName(best.packageName, best.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
}
