package app.fastads;

import android.animation.AnimatorInflater;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Switch;
import android.widget.TextView;

/** One of the apps with ads: a large switch that also says what it has done so far. */
final class AppCard extends FrameLayout {
    private final ImageView picture;
    private final TextView name;
    private final TextView state;
    private final ToggleView toggle;
    private final TimeView time;
    private boolean on;

    AppCard(Context context) {
        super(context);
        inflate(context, R.layout.app_card, this);
        picture = findViewById(R.id.picture);
        picture.setClipToOutline(true); // because the layout can only say that from Android 12
        name = findViewById(R.id.name);
        state = findViewById(R.id.state);
        toggle = findViewById(R.id.toggle);
        time = findViewById(R.id.time);
        int space = (int) (16 * getResources().getDisplayMetrics().density);
        setPadding(space, space, space, space);
        setBackgroundResource(R.drawable.card);
        setStateListAnimator(AnimatorInflater.loadStateListAnimator(context, R.animator.card));
        setClickable(true);
        setFocusable(true);
    }

    void setApp(int appName, Drawable appPicture) {
        name.setText(appName);
        picture.setImageDrawable(appPicture);
        boolean banner = appPicture.getIntrinsicWidth() >= 1.4 * appPicture.getIntrinsicHeight();
        picture.setScaleType(banner ? ImageView.ScaleType.CENTER_CROP // otherwise, it's an icon
                : ImageView.ScaleType.FIT_CENTER);
    }

    /**
     * Shows what's going on with this app.
     *
     * @param isOn whether it's turned on
     * @param works whether its ads are really gone, too
     * @param isProblem whether the text says why they aren't, although you turned it on
     */
    void show(boolean isOn, boolean works, CharSequence text, boolean isProblem) {
        on = isOn;
        state.setText(text);
        state.setTextColor(getContext().getColor(isProblem ? R.color.ad : R.color.soft_text));
        toggle.show(isOn);
        time.show(works);
        setContentDescription(name.getText() + ", " + text);
    }

    /** Left and right stay among the cards. Otherwise, right would go from the last one to "Help". */
    @Override
    public View focusSearch(int direction) {
        View next = super.focusSearch(direction);
        boolean sideways = direction == FOCUS_LEFT || direction == FOCUS_RIGHT;
        return sideways && next != null && next.getParent() != getParent() ? null : next;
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
