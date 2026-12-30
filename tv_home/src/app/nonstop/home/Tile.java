package app.nonstop.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

/** An app or a film: a picture with round corners, and a white frame around it while it has the focus. */
final class Tile extends Cell {
    private static final int EMPTY = 0xff20202a;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint picturePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF area = new RectF();
    private final RectF part = new RectF();
    private final boolean isFilm;

    /** What it stands for: a film or an app. */
    Object subject;

    /** What the page says below the line while this film has the focus. */
    String title = "";
    String details = "";

    /** Where its picture comes from. */
    String link;

    private Bitmap picture;
    private String name = "";
    private int progress = -1;
    private boolean named;

    Tile(Context context, String key, boolean isFilm) {
        super(context, key);
        this.isFilm = isFilm;
        setLongClickable(true);
        textPaint.setTypeface(context.getResources().getFont(R.font.figtree_strong));
        textPaint.setColor(0xffffffff);
    }

    /** Shows this name instead of a picture as long as there's none. */
    void setName(String name) {
        this.name = name;
        invalidate();
    }

    /** Also shows the name below the picture while the tile has the focus. */
    void showNameBelow(boolean named) {
        this.named = named;
        invalidate();
    }

    Bitmap getPicture() {
        return picture;
    }

    void setPicture(Bitmap picture) {
        this.picture = picture;
        picturePaint.setShader(picture == null ? null
                : new BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        fit();
        invalidate();
    }

    /** @param progress in thousandths, or -1 for none */
    void setProgress(int progress) {
        this.progress = progress;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        area.set(0, 0, width, height);
        fit();
    }

    private void fit() {
        if (picture != null && !area.isEmpty()) {
            Matrix matrix = new Matrix();
            matrix.setScale(area.width() / picture.getWidth(), area.height() / picture.getHeight());
            picturePaint.getShader().setLocalMatrix(matrix);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float corner = dp(10);
        if (picture != null) {
            canvas.drawRoundRect(area, corner, corner, picturePaint);
        } else {
            paint.setColor(EMPTY);
            canvas.drawRoundRect(area, corner, corner, paint);
            drawNameInside(canvas);
        }
        if (isFilm) {
            if (light < 1) { // the others step back a little
                paint.setColor(0xff000000);
                paint.setAlpha(Math.round(72 * (1 - light)));
                canvas.drawRoundRect(area, corner, corner, paint);
            }
            drawProgress(canvas);
        }
        if (light > 0) {
            drawFrame(canvas, corner);
            if (named) {
                textPaint.setTextSize(dp(12.5f));
                textPaint.setTextAlign(Paint.Align.CENTER);
                textPaint.setAlpha(Math.round(255 * light));
                CharSequence shown = TextUtils.ellipsize(name, textPaint, area.width() + dp(80), TextUtils.TruncateAt.END);
                canvas.drawText(shown, 0, shown.length(), area.centerX(), area.bottom + dp(20), textPaint);
            }
        }
    }

    private void drawNameInside(Canvas canvas) {
        textPaint.setTextSize(dp(isFilm ? 15 : 14));
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setAlpha(230);
        int width = Math.round(area.width() - dp(24));
        if (width <= 0 || name.isEmpty()) {
            return;
        }
        StaticLayout text = StaticLayout.Builder.obtain(name, 0, name.length(), textPaint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setMaxLines(3)
                .build();
        canvas.save();
        canvas.translate(dp(12), area.centerY() - text.getHeight() / 2f);
        text.draw(canvas);
        canvas.restore();
    }

    private void drawProgress(Canvas canvas) {
        if (progress < 0) {
            return;
        }
        float side = dp(9);
        float bottom = area.bottom - dp(8);
        part.set(side, bottom - dp(3.5f), area.right - side, bottom);
        paint.setColor(0x80000000);
        canvas.drawRoundRect(part, dp(2), dp(2), paint);
        part.right = part.left + Math.max(dp(3.5f), part.width() * progress / 1000);
        paint.setColor(0xffffffff);
        paint.setAlpha(Math.round(178 + 77 * light));
        canvas.drawRoundRect(part, dp(2), dp(2), paint);
    }

    /** With a small gap, because some pictures are white themselves. */
    private void drawFrame(Canvas canvas, float corner) {
        float width = dp(2);
        float distance = dp(2) + width / 2;
        part.set(area);
        part.inset(-distance, -distance);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setColor(0xffffffff);
        paint.setAlpha(Math.round(245 * light));
        canvas.drawRoundRect(part, corner + distance, corner + distance, paint);
        paint.setStyle(Paint.Style.FILL);
    }
}
