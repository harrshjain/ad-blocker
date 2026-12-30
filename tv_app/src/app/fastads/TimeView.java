package app.fastads;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

/** The {@link TimeLine} on an app's card. */
public final class TimeView extends View {
    private static final float LINE = 6; // how wide it is, in dp

    private TimeLine time;
    private boolean whole;
    private float front;
    private ValueAnimator healing;

    public TimeView(Context context, AttributeSet attributes) {
        super(context, attributes);
    }

    void show(boolean isWhole) {
        if (isWhole == whole) {
            return;
        }
        whole = isWhole;
        if (time == null) {
            return; // onSizeChanged takes care of it
        }
        if (healing != null) {
            healing.cancel();
        }
        healing = ValueAnimator.ofFloat(front, whole ? time.end : 0);
        healing.setDuration(700);
        healing.setInterpolator(new AccelerateDecelerateInterpolator());
        healing.addUpdateListener(animation -> {
            front = (float) animation.getAnimatedValue();
            invalidate();
        });
        healing.start();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        float line = LINE * getResources().getDisplayMetrics().density;
        time = new TimeLine(getContext(), 0, width, height / 2f, line, R.color.mint, R.color.yellow);
        front = whole ? time.end : 0;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        time.draw(canvas, front);
    }
}
