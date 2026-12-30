package app.nonstop.home;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The whole page. Knows where the arrow keys lead, and moves up when a line further down gets the focus. */
public final class Page extends FrameLayout {
    /** From top to bottom. */
    final List<Row> rows = new ArrayList<>();

    /** Learns which view has the focus now. */
    Consumer<View> onFocus = view -> { };

    private View content;
    private int scrolled; // in pixels

    public Page(Context context, AttributeSet attributes) {
        super(context, attributes);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        content = findViewById(R.id.content);
    }

    /** The content may be taller than the screen. */
    @Override
    protected void measureChildWithMargins(View child, int widthSpec, int usedWidth, int heightSpec, int usedHeight) {
        super.measureChildWithMargins(child, widthSpec, usedWidth, child != content ? heightSpec
                : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), usedHeight);
    }

    /** If nothing has the focus yet, it starts with the newest film, or with the apps if there's none. */
    @Override
    protected boolean onRequestFocusInDescendants(int direction, Rect from) {
        for (Row row : rows.subList(Math.min(1, rows.size()), rows.size())) {
            if (!row.isEmpty()) {
                return row.chosen().requestFocus();
            }
        }
        return super.onRequestFocusInDescendants(direction, from);
    }

    /** Android's own listener for this stays silent until the page is on the screen, and that may be too late. */
    @Override
    public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        onFocus.accept(focused);
    }

    @Override
    public View focusSearch(View from, int direction) {
        if (from == null || !(from.getParent() instanceof Row)) {
            return super.focusSearch(from, direction);
        }
        Row row = (Row) from.getParent();
        Cell cell = (Cell) from;
        switch (direction) {
            case FOCUS_LEFT:
                return row.beside(cell, -1);
            case FOCUS_RIGHT:
                return row.beside(cell, 1);
            case FOCUS_UP:
                return inNextLine(row, cell, -1);
            case FOCUS_DOWN:
                return inNextLine(row, cell, 1);
            default:
                return super.focusSearch(from, direction);
        }
    }

    private Cell inNextLine(Row row, Cell cell, int step) {
        for (int i = rows.indexOf(row) + step; i >= 0 && i < rows.size(); i += step) {
            if (!rows.get(i).isEmpty()) {
                return rows.get(i).entrance(row, cell);
            }
        }
        return cell;
    }

    /** Moves the page so that you see this line completely, with some space around it. */
    void reveal(Row row) {
        if (getHeight() == 0) { // not on the screen yet, and it starts at its top
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        Rect place = new Rect(0, 0, row.getWidth(), row.getHeight());
        offsetDescendantRectToMyCoords(row, place);
        int least = Math.round(place.bottom + 48 * density) - getHeight();
        int most = Math.round(place.top - 48 * density);
        // What fits on the screen without moving the page is always shown that way.
        int next = least <= 0 ? 0 : Math.max(least, Math.min(scrolled, most));
        if (next != scrolled) {
            scrolled = next;
            content.animate().translationY(-scrolled).setDuration(260).setInterpolator(new DecelerateInterpolator(1.8f));
        }
    }
}
