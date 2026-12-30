package app.fastads;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

/** The switch on an app's card. The card is what the remote can press, so this only shows the state. */
public final class ToggleView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArgbEvaluator colors = new ArgbEvaluator();
    private final int lightKnob;
    private final int darkKnob;
    private Shader fill;
    private boolean on;
    private float knob; // from 0 to 1
    private ValueAnimator moving;

    public ToggleView(Context context, AttributeSet attributes) {
        super(context, attributes);
        lightKnob = context.getColor(R.color.text);
        darkKnob = context.getColor(R.color.night);
    }

    void show(boolean isOn) {
        if (isOn == on) {
            return;
        }
        on = isOn;
        if (moving != null) {
            moving.cancel();
        }
        moving = ValueAnimator.ofFloat(knob, on ? 1 : 0);
        moving.setDuration(220);
        moving.setInterpolator(new AccelerateDecelerateInterpolator());
        moving.addUpdateListener(animation -> {
            knob = (float) animation.getAnimatedValue();
            invalidate();
        });
        moving.start();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        fill = new LinearGradient(0, 0, width, 0, getContext().getColor(R.color.mint),
                getContext().getColor(R.color.lime), Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float width = getWidth();
        float height = getHeight();
        paint.setColor(0x40FFFFFF);
        canvas.drawRoundRect(0, 0, width, height, height / 2, height / 2, paint);
        if (knob > 0) {
            paint.setColor(0xFF000000);
            paint.setAlpha((int) (255 * knob));
            paint.setShader(fill);
            canvas.drawRoundRect(0, 0, width, height, height / 2, height / 2, paint);
            paint.setShader(null);
        }
        paint.setColor((int) colors.evaluate(knob, lightKnob, darkKnob));
        canvas.drawCircle(height / 2 + knob * (width - height), height / 2, height * .39f, paint);
    }
}
