package app.fastads;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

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

    private SharedPreferences settings;
    private LineView line;
    private TextView headline;
    private TextView subline;
    private TextView about;
    private View setup;
    private View home;
    private View lastStep;
    private AppCard hotstar;
    private AppCard prime;

    private final Runnable look = this::refresh;
    private boolean hasHotstar;
    private boolean hasPrime;
    private boolean closing; // whether the last step of the setup is on the screen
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
        hotstar = findViewById(R.id.hotstar);
        prime = findViewById(R.id.prime);

        hotstar.setOnClickListener(view -> settings.edit()
                .putBoolean(AdService.ON, !settings.getBoolean(AdService.ON, true)).apply());
        prime.setOnClickListener(view -> turnPrime());
        explainOnFocus(hotstar, R.string.about_hotstar);
        explainOnFocus(prime, R.string.about_prime);
        findViewById(R.id.allow).setOnClickListener(view -> openAccessSettings());
        findViewById(R.id.close_prime).setOnClickListener(view -> {
            closing = false;
            openPrimePage(this);
        });
        findViewById(R.id.skip).setOnClickListener(view -> {
            closing = false;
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
        hasHotstar = showApp(hotstar, R.string.hotstar, AdService.HOTSTAR);
        hasPrime = showApp(prime, R.string.prime, PrimeGate.PRIME);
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
        if (closing) {
            closing = false;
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
        String trouble = settings.getString(PrimeGate.TROUBLE, null);
        boolean hotstarOn = settings.getBoolean(AdService.ON, true);
        boolean primeOn = settings.getBoolean(AdService.PRIME_ON, false);
        boolean hotstarWorks = hasHotstar && running && hotstarOn;
        boolean primeWorks = hasPrime && running && primeOn && trouble == null;
        int working = (hotstarWorks ? 1 : 0) + (primeWorks ? 1 : 0);
        int all = (hasHotstar ? 1 : 0) + (hasPrime ? 1 : 0);
        closing &= allowed && trouble == null;

        line.show(working, all);
        hotstar.show(hotstarOn, hotstarWorks, getString(hotstarOn ? R.string.on : R.string.off),
                hotstarCount(hotstarWorks));
        prime.show(primeOn, primeWorks, getString(primeOn ? R.string.on : R.string.off),
                primeCount(primeWorks));

        if (!allowed) {
            say(R.string.setup, R.string.setup_more);
            explainAccess();
            open(setup, findViewById(R.id.allow));
        } else if (!running) {
            say(R.string.not_running, R.string.not_running_more);
            open(home, hasHotstar ? hotstar : prime);
        } else if (closing) {
            say(R.string.last_step, R.string.last_step_more);
            open(lastStep, findViewById(R.id.close_prime));
        } else {
            String on = getString(hotstarWorks ? R.string.hotstar : R.string.prime);
            String off = getString(hotstarWorks ? R.string.prime : R.string.hotstar);
            headline.setText(all == 0 ? getString(R.string.none_installed)
                    : working == 0 ? getString(R.string.none_on)
                    : working < 2 ? getString(R.string.one_on, on) : getString(R.string.all_on));
            subline.setText(all == 0 ? getString(R.string.none_installed_more)
                    : hint != 0 ? getString(hint)
                    : working == 0 ? getString(R.string.none_on_more)
                    : working < all ? getString(R.string.one_off, off) : getString(R.string.works));
            if (hasPrime && trouble != null) {
                PrimeGate.Trouble what = PrimeGate.Trouble.valueOf(trouble);
                prime.show(primeOn, false, getString(what.text), primeCount(false));
                subline.setText(what.more);
            }
            // The remote starts on the app that needs you, such as Prime Video after the setup.
            boolean primeFirst = hasPrime && !primeWorks && (hotstarWorks || trouble != null);
            open(home, !hasHotstar || primeFirst ? prime : hotstar);
        }
    }

    private void say(int text, int more) {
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

    private void explainOnFocus(View card, int text) {
        card.setOnFocusChangeListener((view, focused) -> {
            if (focused) {
                about.setText(text);
            }
        });
    }

    private String hotstarCount(boolean works) {
        int breaks = settings.getInt(AdService.HOTSTAR_BREAKS, 0);
        if (!works || breaks == 0) {
            return getString(works ? R.string.ready : R.string.usual);
        }
        String count = getResources().getQuantityString(R.plurals.sped_up, breaks, breaks);
        int minutes = settings.getInt(AdService.HOTSTAR_SAVED, 0) / 60;
        if (minutes == 0) {
            return count;
        }
        return getString(R.string.and_saved, count, minutes < 60 ? getString(R.string.minutes, minutes)
                : getString(R.string.hours, minutes / 60, minutes % 60));
    }

    private String primeCount(boolean works) {
        int breaks = settings.getInt(AdService.PRIME_BREAKS, 0);
        if (!works || breaks == 0) {
            return getString(works ? R.string.ready : R.string.usual);
        }
        return getResources().getQuantityString(R.plurals.left_out, breaks, breaks);
    }

    /** Before this goes on for the first time, Android asks you whether we may use its VPN feature. */
    private void turnPrime() {
        Intent question = settings.getBoolean(AdService.PRIME_ON, false) ? null
                : VpnService.prepare(this);
        if (question == null) {
            setPrime(!settings.getBoolean(AdService.PRIME_ON, false));
        } else {
            startActivityForResult(question, 0);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result == RESULT_OK) {
            setPrime(true);
        } else {
            hint = R.string.refused;
        }
    }

    private void setPrime(boolean on) {
        closing = on;
        hint = 0;
        settings.edit().putBoolean(AdService.PRIME_ON, on).remove(PrimeGate.TROUBLE).apply();
    }

    private boolean isAllowed() {
        return getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(this, AdService.class));
    }

    private void explainAccess() {
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q
                && getSystemService(ActivityManager.class).isLowRamDevice()) {
            ((TextView) findViewById(R.id.setup_text)).setText(R.string.setup_no_memory);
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

    /** Opens the page of Android's settings where you can close Prime Video completely. */
    static void openPrimePage(Context context) {
        open(context, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", PrimeGate.PRIME, null)), new Intent(Settings.ACTION_SETTINGS));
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

    /** Shows an app's card, and returns whether the app is on this TV. */
    private boolean showApp(AppCard card, int name, String app) {
        PackageManager all = getPackageManager();
        try {
            Intent start = all.getLeanbackLaunchIntentForPackage(app);
            Drawable picture = start == null ? null : all.getActivityBanner(start);
            if (picture == null) {
                picture = all.getApplicationBanner(app);
            }
            card.setApp(name, picture == null ? all.getApplicationIcon(app) : picture);
            card.setVisibility(View.VISIBLE);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            card.setVisibility(View.GONE);
            return false;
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
