package app.fastads;

import android.animation.AnimatorInflater;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Switch;
import android.widget.TextView;

/** One of the apps with ads: a large switch that also says what it has done so far. */
public final class AppCard extends FrameLayout {
    private final ImageView picture;
    private final TextView name;
    private final TextView state;
    private final TextView count;
    private final ToggleView toggle;
    private final TimeView time;
    private boolean on;

    public AppCard(Context context, AttributeSet attributes) {
        super(context, attributes);
        inflate(context, R.layout.app_card, this);
        picture = findViewById(R.id.picture);
        picture.setClipToOutline(true); // because the layout can only say that from Android 12
        name = findViewById(R.id.name);
        state = findViewById(R.id.state);
        count = findViewById(R.id.count);
        toggle = findViewById(R.id.toggle);
        time = findViewById(R.id.time);
        int space = (int) (20 * getResources().getDisplayMetrics().density);
        setPadding(space, space, space, space);
        setBackgroundResource(R.drawable.card);
        setStateListAnimator(AnimatorInflater.loadStateListAnimator(context, R.animator.card));
        setClickable(true);
        setFocusable(true);
    }

    void setApp(int appName, Drawable appPicture) {
        name.setText(appName);
        picture.setImageDrawable(appPicture);
        if (appPicture.getIntrinsicWidth() < 1.4 * appPicture.getIntrinsicHeight()) {
            picture.setScaleType(ImageView.ScaleType.FIT_CENTER); // it's an icon, not a banner
        }
    }

    /**
     * Shows what's going on with this app.
     *
     * @param isOn whether you turned it on
     * @param works whether its ads are really gone, too
     */
    void show(boolean isOn, boolean works, String newState, String newCount) {
        on = isOn;
        state.setText(newState);
        state.setTextColor(getContext().getColor(isOn && !works ? R.color.ad : R.color.soft_text));
        count.setText(newCount);
        toggle.show(isOn);
        time.show(works);
        setContentDescription(name.getText() + ", " + newState + ", " + newCount);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return Switch.class.getName();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setCheckable(true);
        info.setChecked(on);
    }
}
