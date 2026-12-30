package app.fastads;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.widget.Toast;

/**
 * Says that the ads are being skipped. While Hotstar's ads run at 16x, its picture stands still, and
 * without this, it would look as if the TV had crashed.
 */
final class Note {
    /** On Android 10, a message stays for 3.5 seconds, so another one takes over before that. */
    private static final long AGAIN = 3000;

    /** Two ads can have a short pause between them. */
    private static final long PAUSE = 400;

    private final Context context;
    private final Handler handler;
    private final Runnable open = this::open;
    private final Runnable close = this::close;
    private Toast toast; // null while there is none

    Note(Context context, Handler handler) {
        this.context = context;
        this.handler = handler;
    }

    void show(boolean show) {
        handler.removeCallbacks(close);
        if (!show) {
            handler.postDelayed(close, PAUSE);
        } else if (toast == null) {
            open();
        }
    }

    private void open() {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) {
            toast = plain();
        } else {
            toast = withLogo();
            handler.postDelayed(open, AGAIN);
        }
        toast.show();
    }

    /**
     * Newer versions only let an app show plain text while another one is open. There, the next
     * message has to wait until this one is gone. If it's already in line when the ads are over,
     * Android 14 may show it anyway, and doesn't take it away again.
     */
    private Toast plain() {
        Toast message = Toast.makeText(context, R.string.skipping, Toast.LENGTH_LONG);
        message.addCallback(new Toast.Callback() {
            @Override
            public void onToastHidden() {
                if (message == toast) {
                    toast = null;
                    if (!handler.hasCallbacks(close)) {
                        open(); // because the ads aren't over
                    }
                }
            }
        });
        return message;
    }

    private Toast withLogo() {
        int side = (int) (48 * context.getResources().getDisplayMetrics().density);
        Toast message = new Toast(context);
        message.setView(View.inflate(new ContextThemeWrapper(context, R.style.App), R.layout.note, null));
        message.setGravity(Gravity.TOP | Gravity.END, side, side * 27 / 48);
        message.setDuration(Toast.LENGTH_LONG);
        return message;
    }

    private void close() {
        handler.removeCallbacks(open);
        if (toast != null) {
            toast.cancel();
            toast = null;
        }
    }
}
