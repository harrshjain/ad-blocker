package app.fastads;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.LinearInterpolator;

/**
 * The logo, as wide as the screen: one line that forms a play sign and runs on. It's also a
 * {@link TimeLine}, so it shows from across the room whether ads get through. While there are none,
 * a light runs along it. All sizes are in dp, because the canvas is scaled.
 */
public final class LineView extends View {
    // The corners of the play sign, on the middle of the line.
    private static final float LEFT = 74;
    private static final float TOP = 74;
    private static final float BOTTOM = 158;
    private static final float TIP = 150;

    private static final float LINE = 14; // how wide the line is
    private static final float CORNER = 11; // the radius of the corners
    private static final float GAP = 3.4f; // beside the line, where it crosses itself
    private static final float LOGO = TIP + LINE; // where the logo ends and the time line goes on

    private static final float LIGHT = 60; // the radius of the light
    private static final long WAY = 3600; // how long the light takes for the line, in milliseconds
    private static final long PAUSE = 1400;

    private final float dp = getResources().getDisplayMetrics().density;
    private final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF logoPlace = new RectF(0, 0, LOGO, BOTTOM + LINE);
    private final float[] spot = new float[2];

    private TimeLine time;
    private PathMeasure way;
    private Bitmap logo;
    private Bitmap brokenLogo;

    private int on; // for how many apps the ads are gone
    private int all;
    private float front; // left of this, the line is whole
    private float goal; // where the front belongs
    private ValueAnimator healing; // moves the front there
    private ValueAnimator travel; // moves the light, or null
    private float lightAt; // a part of its way
    private boolean visible;

    public LineView(Context context, AttributeSet attributes) {
        super(context, attributes);
        int lime = context.getColor(R.color.lime);
        glow.setShader(new RadialGradient(0, 0, LIGHT,
                new int[] {lime & 0x50FFFFFF, lime & 0x18FFFFFF, lime & 0xFFFFFF},
                new float[] {0, .5f, 1}, Shader.TileMode.CLAMP));
        shine.setShader(new RadialGradient(0, 0, LIGHT, 0xF0FFFFFF, 0xFFFFFF, Shader.TileMode.CLAMP));
        shine.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
    }

    /** Shows for how many of the apps the ads are gone. */
    void show(int newOn, int newAll) {
        on = newOn;
        all = newAll;
        if (time != null) { // otherwise, onSizeChanged takes care of it
            heal();
        }
    }

    private void heal() {
        float newGoal = on == 0 ? 0 : on < all ? time.halfway : time.end;
        if (newGoal == goal) {
            return;
        }
        goal = newGoal;
        stopLight();
        if (healing != null) {
            healing.cancel();
        }
        healing = ValueAnimator.ofFloat(front, goal);
        healing.setDuration(400 + (long) (900 * Math.abs(goal - front) / time.end));
        healing.setInterpolator(new AccelerateDecelerateInterpolator());
        healing.addUpdateListener(animation -> {
            front = (float) animation.getAnimatedValue();
            startLight();
            invalidate();
        });
        healing.start();
    }

    /** If the line is whole, and stays like that. */
    private void startLight() {
        if (travel == null && time != null && front == time.end && goal == time.end && visible
                && ValueAnimator.areAnimatorsEnabled()) {
            travel = ValueAnimator.ofFloat(0, (float) (WAY + PAUSE) / WAY);
            travel.setDuration(WAY + PAUSE);
            travel.setInterpolator(new LinearInterpolator());
            travel.setRepeatCount(ValueAnimator.INFINITE);
            travel.addUpdateListener(animation -> {
                boolean wasThere = lightAt <= 1;
                lightAt = (float) animation.getAnimatedValue();
                if (wasThere || lightAt <= 1) {
                    invalidate();
                }
            });
            travel.start();
        }
    }

    private void stopLight() {
        if (travel != null) {
            travel.cancel();
            travel = null;
        }
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        visible = isVisible;
        if (visible) {
            startLight();
        } else {
            stopLight();
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        float right = width / dp + LINE;
        time = new TimeLine(getContext(), LOGO - LINE, right, BOTTOM, LINE, R.color.lime, R.color.yellow);
        Path line = new Path();
        line.moveTo(-LINE, BOTTOM);
        corner(line, -LINE, BOTTOM, LEFT, BOTTOM, TIP, (TOP + BOTTOM) / 2, 2 * CORNER);
        overTheTop(line, right);
        way = new PathMeasure(line, false);
        logo = logo(R.color.teal, R.color.mint, R.color.lime);
        brokenLogo = logo(R.color.broken_dark, R.color.broken, R.color.broken);
        heal(); // so when the app opens, the line grows from the left
    }

    /** The line comes in from the left, goes up to the tip, back over the top, and out to the right. */
    private Bitmap logo(int start, int middle, int end) {
        Bitmap picture = Bitmap.createBitmap((int) (logoPlace.width() * dp),
                (int) (logoPlace.height() * dp), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(picture);
        canvas.scale(dp, dp);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        float half = (TOP + BOTTOM) / 2;

        Path up = new Path();
        up.moveTo(-LINE, BOTTOM);
        corner(up, -LINE, BOTTOM, LEFT, BOTTOM, TIP, half, 2 * CORNER);
        up.lineTo(TIP - 2 * CORNER, half + 2 * CORNER * (BOTTOM - half) / (TIP - LEFT));
        paint.setStrokeWidth(LINE);
        paint.setShader(gradient(0, BOTTOM, TIP - 2 * CORNER, half, start, middle));
        canvas.drawPath(up, paint);

        // It crosses itself, so make room for the part that lies on top.
        Path down = new Path();
        down.moveTo(LEFT, half);
        corner(down, LEFT, TOP, LEFT, BOTTOM, LOGO + LINE, BOTTOM, CORNER);
        down.lineTo(LOGO + LINE, BOTTOM);
        paint.setShader(null);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        paint.setStrokeWidth(LINE + 2 * GAP);
        canvas.drawPath(down, paint);
        paint.setXfermode(null);

        Path over = new Path();
        over.moveTo(TIP - 2 * CORNER - 1, half + (2 * CORNER + 1) * (BOTTOM - half) / (TIP - LEFT));
        overTheTop(over, LEFT + 2 * CORNER);
        paint.setStrokeWidth(LINE);
        paint.setShader(new LinearGradient(TIP, half, LEFT, BOTTOM,
                new int[] {getContext().getColor(middle), getContext().getColor(middle),
                        getContext().getColor(end)}, new float[] {0, .3f, .75f}, Shader.TileMode.CLAMP));
        canvas.drawPath(over, paint);
        paint.setShader(null);
        paint.setColor(getContext().getColor(end));
        canvas.drawLine(LEFT + CORNER, BOTTOM, LOGO, BOTTOM, paint);
        return picture;
    }

    /** From the lower side of the play sign around the rest of it, and on to the right. */
    private static void overTheTop(Path line, float right) {
        float half = (TOP + BOTTOM) / 2;
        corner(line, LEFT, BOTTOM, TIP, half, LEFT, TOP, CORNER);
        corner(line, TIP, half, LEFT, TOP, LEFT, BOTTOM, CORNER);
        corner(line, LEFT, TOP, LEFT, BOTTOM, right, BOTTOM, CORNER);
        line.lineTo(right, BOTTOM);
    }

    /** Goes on from A around the corner B towards C. */
    private static void corner(Path line, float ax, float ay, float bx, float by, float cx, float cy,
            float radius) {
        double before = Math.hypot(bx - ax, by - ay);
        double after = Math.hypot(cx - bx, cy - by);
        double inX = (bx - ax) / before;
        double inY = (by - ay) / before;
        double outX = (cx - bx) / after;
        double outY = (cy - by) / after;
        double turn = Math.acos(inX * outX + inY * outY);
        double far = radius * Math.tan(turn / 2); // from B to where the curve starts and ends
        double near = far - radius * Math.tan(turn / 4) * 4 / 3; // that is nearly a circle
        line.lineTo((float) (bx - inX * far), (float) (by - inY * far));
        line.cubicTo((float) (bx - inX * near), (float) (by - inY * near),
                (float) (bx + outX * near), (float) (by + outY * near),
                (float) (bx + outX * far), (float) (by + outY * far));
    }

    private Shader gradient(float x, float y, float toX, float toY, int from, int to) {
        return new LinearGradient(x, y, toX, toY, getContext().getColor(from),
                getContext().getColor(to), Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.scale(dp, dp);
        boolean light = true;
        if (front != goal) {
            spot[0] = front;
            spot[1] = BOTTOM;
        } else if (travel != null && lightAt <= 1) {
            way.getPosTan(lightAt * way.getLength(), spot, null);
        } else {
            light = false;
        }
        if (light) {
            canvas.translate(spot[0], spot[1]);
            canvas.drawCircle(0, 0, LIGHT, glow);
            canvas.translate(-spot[0], -spot[1]);
        }
        drawLine(canvas);
        if (light) { // the same again around the light, where it shines on the line only
            canvas.translate(spot[0], spot[1]);
            canvas.saveLayer(-LIGHT, -LIGHT, LIGHT, LIGHT, null);
            canvas.translate(-spot[0], -spot[1]);
            drawLine(canvas);
            canvas.translate(spot[0], spot[1]);
            canvas.drawCircle(0, 0, LIGHT, shine);
            canvas.restore();
        }
    }

    private void drawLine(Canvas canvas) {
        time.draw(canvas, front);
        if (front > 0) {
            canvas.save();
            canvas.clipRect(0, 0, front, logoPlace.bottom);
            canvas.drawBitmap(logo, null, logoPlace, smooth);
            canvas.restore();
        }
        if (front < LOGO) {
            canvas.save();
            canvas.clipRect(front, 0, LOGO, logoPlace.bottom);
            canvas.drawBitmap(brokenLogo, null, logoPlace, smooth);
            canvas.restore();
        }
    }
}
