package app.fastads;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.VpnService;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.Switch;
import android.widget.TextView;

/**
 * The app's only screen: a switch for each app, and help if it isn't allowed to work yet. The switches
 * don't save their own state (see main.xml), because restoring it would look as if you pressed them.
 */
public final class MainActivity extends Activity
        implements SharedPreferences.OnSharedPreferenceChangeListener {
    private SharedPreferences settings;
    private Switch hotstar;
    private Switch prime;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        settings = AdService.settings(this);
        hotstar = findViewById(R.id.hotstar);
        prime = findViewById(R.id.prime);
        hotstar.setOnCheckedChangeListener((view, checked) -> save(AdService.ON, checked));
        prime.setOnCheckedChangeListener(this::turnPrime);
        if (!isInstalled(PrimeGate.PRIME)) {
            prime.setVisibility(View.GONE);
            findViewById(R.id.about_prime).setVisibility(View.GONE);
        }
        findViewById(R.id.allow).setOnClickListener(view -> openAccessSettings());
    }

    @Override
    protected void onResume() {
        super.onResume();
        settings.registerOnSharedPreferenceChangeListener(this);
        onSharedPreferenceChanged(settings, null);
        boolean allowed = getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(this, AdService.class));
        findViewById(R.id.switches).setVisibility(allowed ? View.VISIBLE : View.GONE);
        findViewById(R.id.missing).setVisibility(allowed ? View.GONE : View.VISIBLE);
        if (getCurrentFocus() == null) {
            findViewById(allowed ? R.id.hotstar : R.id.allow).requestFocus();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        settings.unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences all, String name) {
        hotstar.setChecked(settings.getBoolean(AdService.ON, true));
        prime.setChecked(settings.getBoolean(AdService.PRIME_ON, false));
    }

    private void save(String setting, boolean on) {
        settings.edit().putBoolean(setting, on).apply();
    }

    /** Before this goes on for the first time, Android asks you whether we may use its VPN feature. */
    private void turnPrime(CompoundButton view, boolean on) {
        if (on == settings.getBoolean(AdService.PRIME_ON, false)) {
            return;
        }
        Intent question = on ? VpnService.prepare(this) : null;
        if (question == null) {
            save(AdService.PRIME_ON, on);
        } else {
            startActivityForResult(question, 0);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        save(AdService.PRIME_ON, result == RESULT_OK);
    }

    private boolean isInstalled(String app) {
        try {
            getPackageManager().getPackageInfo(app, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openAccessSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (ActivityNotFoundException noSuchPage) {
            TextView explanation = findViewById(R.id.why);
            explanation.setText(R.string.no_settings_page);
        }
    }
}
