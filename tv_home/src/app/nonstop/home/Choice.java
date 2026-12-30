package app.nonstop.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/** What else you can do with an app or a film. Opens when OK is held down. */
final class Choice extends FrameLayout {
    private final ViewGroup options;

    Choice(Context context, Bitmap picture, CharSequence name) {
        super(context);
        LayoutInflater.from(context).inflate(R.layout.choice, this);
        options = findViewById(R.id.options);
        ImageView image = findViewById(R.id.picture);
        image.setImageBitmap(picture);
        image.setClipToOutline(true); // because the layout can only say that from Android 12
        image.setVisibility(picture == null ? GONE : VISIBLE);
        this.<TextView>findViewById(R.id.name).setText(name);
        setBackgroundColor(0x99000000);
        setAlpha(0);
        animate().alpha(1).setDuration(140);
    }

    void add(int text, Runnable action) {
        TextView option = (TextView) LayoutInflater.from(getContext()).inflate(R.layout.option, options, false);
        option.setText(text);
        option.setOnClickListener(view -> action.run());
        options.addView(option);
    }

    void takeFocus() {
        options.getChildAt(0).requestFocus();
    }

    /** The focus stays in here until one of the options or Back is pressed. */
    @Override
    public View focusSearch(View from, int direction) {
        int place = options.indexOfChild(from) + (direction == FOCUS_DOWN ? 1 : direction == FOCUS_UP ? -1 : 0);
        return place < 0 || place >= options.getChildCount() ? from : options.getChildAt(place);
    }
}
