package app.nonstop.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** The page's background. A new one fades in over the old one. */
public final class Backdrop extends View {
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final RectF area = new RectF();
    private Bitmap picture;
    private Bitmap before; // only while the new one fades in
    private Bitmap waiting; // comes after that
    private float shown = 1;

    public Backdrop(Context context, AttributeSet attributes) {
        super(context, attributes);
    }

    void show(Bitmap next) {
        if (before != null) {
            waiting = next;
            return;
        }
        before = picture;
        picture = next;
        if (before == null) { // the very first one
            invalidate();
            return;
        }
        ValueAnimator fade = ValueAnimator.ofFloat(0, 1).setDuration(420);
        fade.addUpdateListener(animator -> {
            shown = (float) animator.getAnimatedValue();
            invalidate();
            if (shown == 1) {
                before = null;
                if (waiting != null) {
                    Bitmap following = waiting;
                    waiting = null;
                    show(following);
                }
            }
        });
        fade.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        area.set(0, 0, getWidth(), getHeight());
        if (before != null) {
            paint.setAlpha(255);
            canvas.drawBitmap(before, null, area, paint);
        }
        if (picture != null) {
            paint.setAlpha(Math.round(255 * shown));
            canvas.drawBitmap(picture, null, area, paint);
        }
    }
}
