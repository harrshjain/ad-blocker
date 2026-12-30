package app.fastads;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;

/**
 * Draws a movie's time line. Where the ads are gone, it runs on without a gap. Where they aren't,
 * it's broken, and has the yellow marks that video apps show for ad breaks.
 */
final class TimeLine {
    /** Where the ad breaks are, as parts of the length. */
    private static final float[] BREAKS = {.24f, .5f, .76f};

    /** Up to here, the line is whole if all of the ads are gone. */
    final float end;

    private final float left;
    private final float right;
    private final float middle;
    private final float width; // of the line
    private final float gap; // half of the one for an ad break
    private final Paint whole = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint broken = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);

    TimeLine(Context context, float left, float right, float middle, float width, int from, int to) {
        this.left = left;
        this.right = right;
        this.middle = middle;
        this.width = width;
        gap = width * 1.9f;
        end = right + width;
        whole.setShader(new LinearGradient(left, 0, right, 0, context.getColor(from),
                context.getColor(to), Shader.TileMode.CLAMP));
        broken.setColor(context.getColor(R.color.broken));
        mark.setColor(context.getColor(R.color.ad));
    }

    /** Up to here, the line is whole if the ads are gone in this many of all apps. */
    float front(int on, int all) {
        return on == 0 ? 0 : on == all ? end
                : center(BREAKS[Math.round(4f * on / all) - 1]) - 5 * gap; // it stops before a mark
    }

    private float center(float at) {
        return left + at * (right - left);
    }

    /** Left of the front, the line is whole. */
    void draw(Canvas canvas, float front) {
        float top = middle - width / 2;
        float bottom = middle + width / 2;
        if (front < right) {
            canvas.save();
            canvas.clipRect(Math.max(front - width / 2, left), middle - gap, right, middle + gap);
            float from = left;
            for (float at : BREAKS) {
                float center = center(at);
                // The gap closes when the front comes near.
                float open = Math.max(0, Math.min(1, (center - front) / (4 * gap)));
                float half = gap * open;
                canvas.drawRoundRect(from, top, center - half, bottom, width / 2, width / 2, broken);
                canvas.drawCircle(center, middle, width * .62f * open, mark);
                from = center + half;
            }
            canvas.drawRoundRect(from, top, right, bottom, width / 2, width / 2, broken);
            canvas.restore();
        }
        if (front > left) {
            canvas.drawRoundRect(left, top, Math.min(front, right), bottom, width / 2, width / 2, whole);
        }
    }
}
