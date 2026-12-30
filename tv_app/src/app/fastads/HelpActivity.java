package app.fastads;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/** Answers for the most likely questions. The answer follows the remote, so nothing has to be opened. */
public final class HelpActivity extends Activity {
    private static final int[][] TOPICS = {
        {R.string.help_prime_ads, R.string.help_prime_ads_text},
        {R.string.help_prime_start, R.string.help_prime_start_text},
        {R.string.help_hotstar_stuck, R.string.help_hotstar_stuck_text},
        {R.string.help_hotstar_account, R.string.help_hotstar_account_text},
        {R.string.help_youtube, R.string.help_youtube_text},
        {R.string.help_privacy, R.string.help_privacy_text},
        {R.string.help_about, R.string.help_about_text},
    };

    private ViewGroup topics;
    private View answer;
    private View action;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.help);
        topics = findViewById(R.id.topics);
        answer = findViewById(R.id.answer);
        action = findViewById(R.id.action);
        action.setOnClickListener(view -> MainActivity.openPrimePage(this));
        for (int[] topic : TOPICS) {
            TextView row = (TextView) LayoutInflater.from(this).inflate(R.layout.topic, topics, false);
            row.setText(topic[0]);
            row.setOnFocusChangeListener((view, focused) -> {
                if (focused && !view.isActivated()) {
                    show(topic, view);
                }
            });
            topics.addView(row);
        }
        show(TOPICS[0], topics.getChildAt(0));
        topics.getChildAt(0).requestFocus();
    }

    private void show(int[] topic, View row) {
        for (int i = 0; i < topics.getChildCount(); i++) {
            topics.getChildAt(i).setActivated(topics.getChildAt(i) == row);
        }
        ((TextView) findViewById(R.id.title)).setText(topic[0]);
        ((TextView) findViewById(R.id.text)).setText(getString(topic[1], version()));
        action.setVisibility(topic == TOPICS[0] && isInstalled(PrimeGate.PRIME)
                ? View.VISIBLE : View.GONE);
        answer.setAlpha(0);
        answer.animate().alpha(1).setDuration(200);
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    private boolean isInstalled(String app) {
        try {
            getPackageManager().getPackageInfo(app, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
