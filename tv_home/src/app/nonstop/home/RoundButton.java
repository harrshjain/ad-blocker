package app.nonstop.home;

import android.animation.ArgbEvaluator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;

/** One of the round buttons at the top right. Its name appears below it while it has the focus. */
final class RoundButton extends Cell {
    private static final int GLASS = 0x21ffffff;
    private static final int WHITE = 0xffffffff;
    private static final int DARK = 0xff14141c;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArgbEvaluator between = new ArgbEvaluator();
    private Drawable icon;
    private int iconId;

    RoundButton(Context context, String key) {
        super(context, key);
        paint.setTypeface(context.getResources().getFont(R.font.figtree_strong));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(dp(11.5f));
    }

    void show(int iconId, int nameId) {
        setContentDescription(getContext().getString(nameId));
        if (iconId != this.iconId) { // the strength of the Wi-Fi changes all the time, but not this
            this.iconId = iconId;
            icon = getContext().getDrawable(iconId).mutate();
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float middle = getWidth() / 2f;
        paint.setColor((int) between.evaluate(light, GLASS, WHITE));
        canvas.drawCircle(middle, middle, middle, paint);
        paint.setColor(GLASS);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawCircle(middle, middle, middle, paint);
        paint.setStyle(Paint.Style.FILL);
        if (icon != null) {
            int size = Math.round(dp(18));
            int start = Math.round(middle - size / 2f);
            icon.setBounds(start, start, start + size, start + size);
            icon.setTint((int) between.evaluate(light, WHITE, DARK));
            icon.draw(canvas);
        }
        if (light > 0) {
            paint.setColor(WHITE);
            paint.setAlpha(Math.round(255 * light));
            canvas.drawText(getContentDescription().toString(), middle, getHeight() + dp(16), paint);
        }
    }
}
