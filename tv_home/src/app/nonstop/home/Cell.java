package app.nonstop.home;

import android.content.Context;
import android.view.View;
import android.widget.Button;

/** Something on the page that can have the focus. */
abstract class Cell extends View {
    /** Tells it apart from the others, also after the lists have been read again. */
    final String key;

    /** 1 while it has the focus, 0 without, and in between while that changes. */
    float light;

    /** How far from its place it starts when the line is rearranged, in pixels. */
    float slide;

    Cell(Context context, String key) {
        super(context);
        this.key = key;
        setClickable(true);
        setFocusable(true);
        setDefaultFocusHighlightEnabled(false); // the cells show that themselves
    }

    final void light(float now) {
        if (now != light) {
            light = now;
            invalidate();
        }
    }

    final float dp(float size) {
        return size * getResources().getDisplayMetrics().density;
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return Button.class.getName();
    }
}
