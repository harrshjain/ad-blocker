package app.nonstop.home;

/**
 * The same page, but opened from the list of apps while another page is the TV's home page.
 *
 * <p>It's a class of its own because of a trap in Android: a page that was opened like an ordinary app stays
 * one. The Home button would then only bring it up behind the app that you're using.
 */
public final class PreviewActivity extends HomeActivity {
    @Override
    void leave() {
        finish();
    }
}
