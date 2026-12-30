package app.nonstop.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A line of cells. The one with the focus is larger than the others. */
public final class Row extends ViewGroup {
    /** The line moves so that the large cell is always at its left end, and that one pushes the others aside. */
    static final int MOVING = 0;

    /** All cells fit in, and the lines above and below have the same columns. */
    static final int COLUMNS = 1;

    /** The cells are at the right end. */
    static final int RIGHT = 2;

    private static final int TIME = 220; // in milliseconds

    private final List<Cell> cells = new ArrayList<>();
    private final DecelerateInterpolator slowing = new DecelerateInterpolator(1.8f);

    private int kind;
    private int cellWidth;
    private int gap;
    private int edge;
    private float growth;

    private Cell chosen; // has the focus, or had it last
    private float position; // which one is large, with a fraction while that changes
    private float light; // 1 while the focus is in this line
    private float sliding; // 1 when the cells start moving to new places, 0 when they are there
    private ValueAnimator change;
    private ValueAnimator slide;

    public Row(Context context) {
        this(context, null);
    }

    public Row(Context context, AttributeSet attributes) {
        super(context, attributes);
        setClipChildren(false);
    }

    /**
     * How the line looks, in dp.
     *
     * @param edge the space next to the first cell, or to the last one if they are at the right end
     * @param growth how much larger the cell with the focus is, 0.1 for a tenth
     */
    Row shape(int kind, float cellWidth, float gap, float edge, float growth) {
        float density = getResources().getDisplayMetrics().density;
        this.kind = kind;
        this.cellWidth = Math.round(cellWidth * density);
        this.gap = Math.round(gap * density);
        this.edge = Math.round(edge * density);
        this.growth = growth;
        return this;
    }

    boolean isEmpty() {
        return cells.isEmpty();
    }

    List<Cell> cells() {
        return cells;
    }

    /** Where the focus was last. */
    Cell chosen() {
        return chosen;
    }

    /** The next cell in this line, or the same one at its end. */
    Cell beside(Cell cell, int step) {
        int place = cells.indexOf(cell) + step;
        return place < 0 || place >= cells.size() ? cell : cells.get(place);
    }

    /** The cell that gets the focus when it comes from a cell in another line. */
    Cell entrance(Row from, Cell cell) {
        if (kind != COLUMNS || from.kind != COLUMNS) {
            return chosen;
        }
        return cells.get(Math.min(from.cells.indexOf(cell), cells.size() - 1));
    }

    /** Takes these cells instead. The ones that stay move to their new places. */
    void show(List<? extends Cell> next) {
        Map<Cell, Float> places = places();
        boolean hadFocus = hasFocus();
        int place = Math.max(0, cells.indexOf(chosen));
        cells.clear();
        cells.addAll(next);
        for (Cell cell : cells) {
            if (cell.getParent() != this) {
                boolean focused = cell.isFocused();
                if (cell.getParent() != null) {
                    ((Row) cell.getParent()).giveAway(cell);
                }
                addView(cell);
                if (focused) {
                    cell.requestFocus();
                }
            }
        }
        if (!cells.contains(chosen)) {
            chosen = cells.isEmpty() ? null : cells.get(Math.min(place, cells.size() - 1));
            if (hadFocus && chosen != null) {
                chosen.requestFocus();
            }
        }
        for (int i = getChildCount() - 1; i >= 0; i--) {
            if (!cells.contains(getChildAt(i))) {
                removeViewAt(i);
            }
        }
        moveFrom(places);
    }

    /** Back to the first cell. Only while the focus is in another line. */
    void toStart() {
        if (!cells.isEmpty()) {
            chosen = cells.get(0);
            change(0, 0);
        }
    }

    private void giveAway(Cell cell) {
        cells.remove(cell);
        removeView(cell);
        if (chosen == cell) {
            chosen = cells.isEmpty() ? null : cells.get(0);
        }
    }

    /** Swaps a cell with the one next to it. */
    void move(Cell cell, int step) {
        int place = cells.indexOf(cell);
        if (place + step >= 0 && place + step < cells.size()) {
            Map<Cell, Float> places = places();
            cells.remove(place);
            cells.add(place + step, cell);
            moveFrom(places);
        }
    }

    /** The focus is now on this cell of the line. */
    void choose(Cell cell) {
        chosen = cell;
        int place = cells.indexOf(cell);
        if (light == 0) {
            position = place;
        }
        change(place, 1);
    }

    /** The focus is in another line. */
    void rest() {
        change(Math.max(0, cells.indexOf(chosen)), 0); // and not where it is just now, on its way there
    }

    private void change(float newPosition, float newLight) {
        if (change != null) {
            change.cancel();
        }
        float oldPosition = position;
        float oldLight = light;
        if (oldPosition == newPosition && oldLight == newLight) {
            return;
        }
        change = ValueAnimator.ofFloat(0, 1).setDuration(TIME);
        change.setInterpolator(slowing);
        change.addUpdateListener(animator -> {
            float done = (float) animator.getAnimatedValue();
            position = oldPosition + (newPosition - oldPosition) * done;
            light = oldLight + (newLight - oldLight) * done;
            arrange();
        });
        change.start();
    }

    private Map<Cell, Float> places() {
        Map<Cell, Float> places = new HashMap<>();
        for (Cell cell : cells) {
            places.put(cell, cell.getTranslationX());
        }
        return places;
    }

    private void moveFrom(Map<Cell, Float> places) {
        if (change != null) {
            change.cancel();
        }
        light = hasFocus() ? 1 : 0;
        position = Math.max(0, cells.indexOf(chosen));
        sliding = 0;
        arrange();
        boolean moves = false;
        for (Cell cell : cells) {
            Float before = places.get(cell);
            cell.slide = before == null ? 0 : before - cell.getTranslationX();
            moves |= Math.abs(cell.slide) >= 1;
        }
        if (slide != null) {
            slide.cancel();
        }
        if (moves && isLaidOut()) {
            slide = ValueAnimator.ofFloat(1, 0).setDuration(TIME);
            slide.setInterpolator(slowing);
            slide.addUpdateListener(animator -> {
                sliding = (float) animator.getAnimatedValue();
                arrange();
            });
            sliding = 1;
            arrange();
            slide.start();
        }
    }

    private void arrange() {
        int step = cellWidth + gap;
        float x = kind == RIGHT ? getWidth() - edge - cells.size() * step + gap
                : kind == MOVING ? edge - position * step : edge;
        for (int i = 0; i < cells.size(); i++) {
            Cell cell = cells.get(i);
            float near = light * Math.max(0, 1 - Math.abs(i - position));
            cell.setScaleX(1 + growth * near);
            cell.setScaleY(1 + growth * near);
            cell.setTranslationX(x + cell.slide * sliding);
            cell.light(near);
            x += step + (kind == MOVING ? cellWidth * growth * near : 0);
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int height = MeasureSpec.getSize(heightSpec);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cellWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), height);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        for (int i = 0; i < getChildCount(); i++) {
            Cell cell = (Cell) getChildAt(i);
            cell.layout(0, 0, cellWidth, bottom - top);
            cell.setPivotX(kind == MOVING ? 0 : cellWidth / 2f);
            cell.setPivotY((bottom - top) / 2f);
        }
        arrange();
    }
}
