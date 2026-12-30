package app.fastads;

import android.content.SharedPreferences;

/** The apps whose ads Nonstop takes care of, in the order of its screen. */
enum App {
    HOTSTAR("in.startv.hotstar", "on", "hotstarBreaks",
            R.string.hotstar, R.string.about_hotstar, R.string.ready, R.plurals.sped_up),
    PRIME("com.amazon.amazonvideo.livingroom", "prime", "primeBreaks",
            R.string.prime, R.string.about_prime, R.string.ready, R.plurals.left_out),
    SONY("com.sonyliv", "sonyliv", "sonylivVideos",
            R.string.sony, R.string.about_sony, R.string.ready_videos, R.plurals.ads_left_out),
    ZEE("com.graymatrix.did", "zee5", "zee5Videos",
            R.string.zee, R.string.about_zee, R.string.ready_videos, R.plurals.ads_left_out);

    /** Its package. */
    final String id;

    /** Setting: whether you turned it on here. */
    final String on;

    /** Setting: how many ad breaks were sped up or left out so far, or for how many videos. */
    final String count;

    // Its texts.
    final int title;
    final int about;
    final int ready; // for when there's nothing to count yet
    final int counted;

    App(String id, String on, String count, int title, int about, int ready, int counted) {
        this.id = id;
        this.on = on;
        this.count = count;
        this.title = title;
        this.about = about;
        this.ready = ready;
        this.counted = counted;
    }

    /** Whether {@link Gate} takes care of it. That needs your OK first. */
    boolean usesGate() {
        return this != HOTSTAR;
    }

    boolean isOn(SharedPreferences settings) {
        return settings.getBoolean(on, !usesGate());
    }
}
