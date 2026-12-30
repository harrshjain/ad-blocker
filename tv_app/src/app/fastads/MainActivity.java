package app.fastads;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.icu.text.ListFormatter;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The app's main screen: a switch for each app, and before that the steps to set it up. The line at
 * the top shows whether ads get through.
 */
public final class MainActivity extends Activity
        implements SharedPreferences.OnSharedPreferenceChangeListener {
    /** Setting: whether this screen was open since the app has its new name. */
    private static final String KNOWS_NAME = "knowsName";

    /** How long Android may take to start our service, in milliseconds. */
    private static final long PATIENCE = 5000;

    /** Whether you're in Android's settings to allow it. After that, the app comes back by itself. */
    private static boolean allowing;

    private final Map<App, AppCard> cards = new EnumMap<>(App.class);
    private final Set<App> installed = EnumSet.noneOf(App.class);
    private final Set<App> closing = EnumSet.noneOf(App.class); // for the last step of the setup
    private final Runnable look = this::refresh;

    private SharedPreferences settings;
    private LineView line;
    private TextView headline;
    private TextView subline;
    private TextView about;
    private View setup;
    private View home;
    private View lastStep;
    private LinearLayout row; // of the cards

    private int hint; // what to say below the headline before anything else, or 0
    private long resumed;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        settings = AdService.settings(this);
        line = findViewById(R.id.line);
        headline = findViewById(R.id.headline);
        subline = findViewById(R.id.subline);
        about = findViewById(R.id.about);
        setup = findViewById(R.id.setup);
        home = findViewById(R.id.home);
        lastStep = findViewById(R.id.last_step);
        row = findViewById(R.id.cards);

        for (App app : App.values()) {
            AppCard card = new AppCard(this);
            card.setOnClickListener(view -> press(app));
            card.setOnFocusChangeListener((view, focused) -> {
                if (focused) {
                    about.setText(app.about);
                }
            });
            cards.put(app, card);
            row.addView(card, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
        findViewById(R.id.allow).setOnClickListener(view -> openAccessSettings());
        findViewById(R.id.close_app).setOnClickListener(
                view -> openPage(this, closing.iterator().next()));
        findViewById(R.id.skip).setOnClickListener(view -> {
            closing.remove(closing.iterator().next());
            refresh();
        });
        findViewById(R.id.help).setOnClickListener(
                view -> startActivity(new Intent(this, HelpActivity.class)));

        hint = !settings.contains(KNOWS_NAME) && isUpdate() ? R.string.renamed : 0;
        settings.edit().putBoolean(KNOWS_NAME, true).apply();
    }

    @Override
    protected void onResume() {
        super.onResume();
        allowing = false;
        resumed = SystemClock.elapsedRealtime();
        cards.forEach(this::showApp);
        row.setWeightSum(Math.max(2, installed.size())); // a single card only gets half of the row
        settings.registerOnSharedPreferenceChangeListener(this);
        if (isAllowed()) {
            AdService.wake(this);
        }
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        settings.unregisterOnSharedPreferenceChangeListener(this);
        line.removeCallbacks(look);
    }

    @Override
    public void onBackPressed() {
        if (!closing.isEmpty()) {
            closing.clear();
            refresh();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences all, String name) {
        refresh();
    }

    /** Called when Android has started the service. If you were in its settings for that, that's done. */
    static void comeBack(Context context) {
        if (allowing) {
            context.startActivity(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }
    }

    private void refresh() {
        boolean allowed = isAllowed();
        boolean running = allowed && AdService.isRunning();
        line.removeCallbacks(look);
        if (allowed && !running && SystemClock.elapsedRealtime() - resumed < PATIENCE) {
            line.postDelayed(look, 300);
            running = true; // it will be soon
        }

        Gate.Trouble trouble = Gate.trouble(this);
        boolean stuck = false; // whether the trouble is about an app that you turned on
        List<String> on = new ArrayList<>(); // the names of the apps without ads
        List<String> off = new ArrayList<>(); // and of the others
        View first = findViewById(R.id.help); // the remote starts on the first app that needs you
        for (App app : installed) {
            boolean wanted = app.isOn(settings);
            boolean blocked = wanted && trouble != null && trouble.concerns(app);
            boolean works = wanted && running && !blocked;
            AppCard card = cards.get(app);
            card.show(isOn(app), works, blocked ? getString(trouble.text) : state(app, works),
                    wanted && !works);
            if (on.isEmpty() && off.isEmpty() || !works && off.isEmpty() || blocked && !stuck) {
                first = card;
            }
            stuck |= blocked;
            (works ? on : off).add(getString(app.title));
        }
        line.show(on.size(), installed.size());

        if (!allowed || stuck) {
            closing.clear();
        }
        closing.removeIf(app -> !isOn(app) || isClosed(app));
        if (!allowed) {
            say(getString(R.string.setup), getString(R.string.setup_more));
            explainAccess();
            open(setup, findViewById(R.id.allow));
        } else if (!running) {
            say(getString(R.string.not_running), getString(R.string.not_running_more));
            open(home, first);
        } else if (!closing.isEmpty()) {
            String name = getString(closing.iterator().next().title);
            say(getString(R.string.last_step), getString(R.string.last_step_more, name));
            this.<TextView>findViewById(R.id.last_step_title)
                    .setText(getString(R.string.last_step_title, name));
            this.<TextView>findViewById(R.id.last_step_text)
                    .setText(getString(R.string.last_step_text, name));
            open(lastStep, findViewById(R.id.close_app));
        } else {
            say(summary(on, off), stuck ? getString(trouble.more) : advice(on, off));
            open(home, first);
        }
    }

    private String summary(List<String> on, List<String> off) {
        return installed.isEmpty() ? getString(R.string.none_installed)
                : on.isEmpty() ? getString(R.string.none_on)
                : on.size() == 1 ? getString(R.string.one_on, on.get(0))
                : off.isEmpty() ? getString(R.string.all_on)
                : getString(R.string.some_on, on.size(), installed.size());
    }

    private String advice(List<String> on, List<String> off) {
        return installed.isEmpty() ? getString(R.string.none_installed_more)
                : hint != 0 ? getString(hint)
                : on.isEmpty() ? getString(R.string.none_on_more)
                : off.isEmpty() ? getString(R.string.works)
                : getString(R.string.some_off, ListFormatter.getInstance(Locale.UK).format(off));
    }

    /** What an app's card says if there is no trouble. */
    private String state(App app, boolean works) {
        int count = settings.getInt(app.count, 0);
        if (!works || count == 0) {
            return getString(works ? app.ready : R.string.usual);
        }
        String text = getResources().getQuantityString(app.counted, count, count);
        int minutes = app == App.HOTSTAR ? settings.getInt(AdService.SAVED, 0) / 60 : 0;
        if (minutes == 0) {
            return text;
        }
        return getString(R.string.and_saved, text, minutes < 60 ? getString(R.string.minutes, minutes)
                : getString(R.string.hours, minutes / 60, minutes % 60));
    }

    private void say(String text, String more) {
        headline.setText(text);
        subline.setText(more);
    }

    /** Shows this part of the screen instead of the others. */
    private void open(View part, View first) {
        if (part.getVisibility() == View.VISIBLE) {
            return;
        }
        for (View one : new View[] {setup, home, lastStep}) {
            one.setVisibility(one == part ? View.VISIBLE : View.GONE);
        }
        part.setAlpha(0);
        part.animate().alpha(1).setDuration(300);
        first.requestFocus();
    }

    /** What an app's switch shows. It's off, too, while another VPN app has taken over. */
    private boolean isOn(App app) {
        Gate.Trouble trouble = Gate.trouble(this);
        boolean off = app.usesGate() && trouble != null && trouble.isOff();
        return app.isOn(settings) && !off;
    }

    private void press(App app) {
        boolean on = !isOn(app);
        // Before the first of these apps goes on, Android asks you whether we may use its VPN feature.
        Intent question = on && app.usesGate() ? VpnService.prepare(this) : null;
        if (question == null) {
            turn(app, on);
        } else {
            startActivityForResult(question, app.ordinal());
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result == RESULT_OK) {
            turn(App.values()[request], true);
        } else {
            hint = R.string.refused;
        }
    }

    private void turn(App app, boolean on) {
        hint = 0;
        SharedPreferences.Editor change = settings.edit().putBoolean(app.on, on);
        if (on && app.usesGate()) {
            for (App one : installed) {
                if (one == app || one.isOn(settings) && !isOn(one)) {
                    closing.add(one); // the others come back, too, if another VPN app had taken over
                }
            }
            change.remove(Gate.TROUBLE);
        }
        change.apply(); // which also calls refresh
    }

    /** Whether an app isn't open at all. Android only knows that for sure after a "Force stop". */
    private boolean isClosed(App app) {
        try {
            int flags = getPackageManager().getApplicationInfo(app.id, 0).flags;
            return (flags & ApplicationInfo.FLAG_STOPPED) != 0;
        } catch (PackageManager.NameNotFoundException e) {
            return true;
        }
    }

    private boolean isAllowed() {
        return getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(this, AdService.class));
    }

    private void explainAccess() {
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q
                && getSystemService(ActivityManager.class).isLowRamDevice()) {
            this.<TextView>findViewById(R.id.setup_text).setText(R.string.setup_no_memory);
            findViewById(R.id.setup_path).setVisibility(View.GONE);
            findViewById(R.id.allow).setVisibility(View.GONE);
        }
    }

    /**
     * Opens the settings for notification access. On a TV, that's the page two steps before it: some
     * TVs don't have the page itself, and on others, the remote is stuck there if an app opens it.
     */
    private void openAccessSettings() {
        allowing = true;
        boolean tv = getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
        open(this, new Intent(tv ? Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS
                : Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), new Intent(Settings.ACTION_SETTINGS));
    }

    /** Opens the page of Android's settings where you can close an app completely. */
    static void openPage(Context context, App app) {
        open(context, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", app.id, null)), new Intent(Settings.ACTION_SETTINGS));
    }

    private static void open(Context context, Intent... pages) {
        for (Intent page : pages) {
            try {
                context.startActivity(page);
                return;
            } catch (ActivityNotFoundException | SecurityException e) {
                // This TV doesn't have it, so try the next one.
            }
        }
    }

    /** Shows an app's card, but only if the app is on this TV. */
    private void showApp(App app, AppCard card) {
        PackageManager all = getPackageManager();
        try {
            Intent start = all.getLeanbackLaunchIntentForPackage(app.id);
            Drawable picture = start == null ? null : all.getActivityBanner(start);
            if (picture == null) {
                picture = all.getApplicationBanner(app.id);
            }
            card.setApp(app.title, picture == null ? all.getApplicationIcon(app.id) : picture);
            card.setVisibility(View.VISIBLE);
            installed.add(app);
        } catch (PackageManager.NameNotFoundException e) {
            card.setVisibility(View.GONE);
            installed.remove(app);
        }
    }

    private boolean isUpdate() {
        try {
            PackageInfo me = getPackageManager().getPackageInfo(getPackageName(), 0);
            return me.firstInstallTime != me.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
