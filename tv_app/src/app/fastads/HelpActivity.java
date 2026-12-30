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
        {R.string.help_ads, R.string.help_ads_text},
        {R.string.help_start, R.string.help_start_text},
        {R.string.help_hotstar_stuck, R.string.help_hotstar_stuck_text},
        {R.string.help_hotstar_account, R.string.help_hotstar_account_text},
        {R.string.help_youtube, R.string.help_youtube_text},
        {R.string.help_privacy, R.string.help_privacy_text},
        {R.string.help_about, R.string.help_about_text},
    };

    private ViewGroup topics;
    private View answer;
    private ViewGroup pages; // buttons for the apps' pages in Android's settings

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.help);
        topics = findViewById(R.id.topics);
        answer = findViewById(R.id.answer);
        pages = findViewById(R.id.pages);
        for (App app : App.values()) {
            if (app.usesGate() && isInstalled(app)) {
                TextView button = (TextView) LayoutInflater.from(this).inflate(R.layout.page, pages, false);
                button.setText(app.title);
                button.setOnClickListener(view -> MainActivity.openPage(this, app));
                pages.addView(button);
            }
        }
        for (int[] topic : TOPICS) {
            TextView row = (TextView) LayoutInflater.from(this).inflate(R.layout.topic, topics, false);
            row.setId(View.generateViewId());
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
        pages.setVisibility(topic == TOPICS[0] ? View.VISIBLE : View.GONE);
        if (pages.getChildCount() > 0) {
            pages.getChildAt(0).setNextFocusLeftId(row.getId()); // back to where the remote came from
        }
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

    private boolean isInstalled(App app) {
        try {
            getPackageManager().getPackageInfo(app.id, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
