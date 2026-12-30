package app.fastads;

import android.app.Activity;
import android.view.Menu;

/** A page of the app. */
abstract class Page extends Activity {
    /**
     * There is no menu. Without this, the second press on a remote's menu button opens an empty one. You
     * don't see it, but it catches all other buttons, even Back.
     */
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        return false;
    }
}
