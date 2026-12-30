package app.fastads;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.session.MediaSession;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import com.google.common.util.concurrent.ListenableFuture;

/**
 * Runs the ads at 16x, through a direct connection to Hotstar's player.
 *
 * <p>Android's media controls can't do that: the player, Google's media3, doesn't queue sound faster
 * than 8x, and a TV may not even decode that fast. But media3 has controls of its own, and those can
 * switch a clip's sound and picture off. Then there is nothing to decode, and the player just lets
 * the time run, at any speed. Every ad still plays from start to end.
 *
 * <p>The movie needs its sound, its picture and normal speed back before it goes on. So the last ad
 * ends normally, which also gives the movie time to load.
 *
 * <p>If Hotstar refuses the connection or an ad gets stuck, this puts everything back and leaves the
 * ads to {@link AdLogic}. All times and positions are in milliseconds.
 */
final class AdRunner implements Player.Listener, MediaController.Listener {
    /** Used in turns, because the player only reacts to a request for another speed than before. */
    private static final float FAST = 16;
    private static final float ALSO_FAST = 15.99f;

    /** How often to ask. The player starts every ad at normal speed, whatever speed it claims. */
    private static final long AGAIN = 200;

    /** How much of the last ad plays normally. */
    private static final long TAIL = 1500;

    /** How long an ad may load. After that, it's stuck. */
    private static final long PATIENCE = 15_000;

    /** How often to look for the player's own controls. A busy app can be too slow to answer. */
    private static final int TRIES = 5;

    /** Setting: where the ads interrupted the movie. Kept on disk, in case the app gets killed. */
    private static final String MOVIE_AT = "movieAt";

    interface Owner {
        /** Whether this class takes care of the ads' speed from now on. */
        void onRunner(boolean ready);

        /** An ad break has ended this much earlier than it would have at normal speed, in ms. */
        void onBreakOver(long saved);

        void log(String line);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable askAgain = this::ask;
    private final Runnable end = this::slowDown;
    private final Context context;
    private final MediaSession.Token session;
    private final Owner owner;
    private final SharedPreferences settings;

    private MediaController player; // null until it's connected
    private boolean closed;
    private int tries;

    // About the ad break that plays now.
    private boolean inBreak;
    private boolean slow; // whether the last ad is nearly over, so everything is back to normal
    private long slowSince;
    private boolean paused;
    private int ad;
    private long adSince;
    private long breakSince;
    private long adsBefore; // how long the ads before this one were, all together
    private long adLength; // of this one, as far as we know
    private int endless; // how often in a row the ad played without saying how long it is
    private float asked;

    AdRunner(Context context, MediaSession.Token session, Owner owner) {
        this.context = context;
        this.session = session;
        this.owner = owner;
        settings = AdService.settings(context);
        findControls();
    }

    private void findControls() {
        tries++;
        ListenableFuture<SessionToken> token = SessionToken.createSessionToken(context, session);
        token.addListener(() -> {
            if (closed) {
                return;
            }
            try {
                if (token.get().getType() == SessionToken.TYPE_SESSION) {
                    connect(token.get());
                } else if (tries < TRIES) {
                    handler.postDelayed(this::findControls, 1000);
                } else {
                    fail("Hotstar's player has no controls of its own");
                }
            } catch (Exception e) {
                fail(e.toString());
            }
        }, context.getMainExecutor());
    }

    private void connect(SessionToken token) {
        ListenableFuture<MediaController> connection =
                new MediaController.Builder(context, token).setListener(this).buildAsync();
        connection.addListener(() -> {
            if (closed) {
                MediaController.releaseFuture(connection);
                return;
            }
            try {
                player = connection.get();
            } catch (Exception e) {
                fail("Hotstar refused the connection: " + e);
                return;
            }
            start();
        }, context.getMainExecutor());
    }

    private void start() {
        if (!player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)
                || !player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)
                || !player.isCommandAvailable(Player.COMMAND_GET_TIMELINE)) {
            fail("Hotstar doesn't allow it");
            return;
        }
        owner.log("connected to Hotstar's player");
        owner.onRunner(true);
        if (!player.isPlayingAd() && isBlind()) { // because the app got killed during an ad
            owner.log("the movie has no sound and picture");
            backToNormal();
            goBack();
        }
        player.addListener(this);
        update();
    }

    /** Puts everything back and disconnects. */
    void close() {
        closed = true;
        if (player != null) {
            if (inBreak && !slow) {
                backToNormal();
            }
            player.removeListener(this);
            player.release();
        }
        handler.removeCallbacksAndMessages(null);
    }

    private void fail(String why) {
        owner.log("no 16x: " + why);
        close();
        owner.onRunner(false);
    }

    @Override
    public void onDisconnected(MediaController controller) {
        if (!closed) {
            fail("the connection is gone");
        }
    }

    /** Something about the player has changed. */
    @Override
    public void onEvents(Player same, Player.Events events) {
        if (!closed) {
            update();
        }
    }

    private void update() {
        if (!player.isPlayingAd() || player.isCurrentMediaItemLive()) {
            if (inBreak) {
                finish();
            }
            return;
        }
        boolean begins = !inBreak;
        if (begins) {
            inBreak = true;
            slow = false;
            breakSince = SystemClock.elapsedRealtime();
            adsBefore = -player.getCurrentPosition(); // because we may come in halfway
            adLength = 0;
            settings.edit().putLong(MOVIE_AT, player.getContentPosition()).apply();
        }
        int before = ad;
        ad = 1000 * player.getCurrentAdGroupIndex() + player.getCurrentAdIndexInAdGroup();
        boolean isNew = begins || ad != before;
        if (isNew) {
            owner.log("ad " + (player.getCurrentAdIndexInAdGroup() + 1) + " of " + count() + ", "
                    + player.getDuration() + " ms");
        }
        if (isNew) {
            adsBefore += adLength;
            adLength = 0;
        }
        adLength = Math.max(adLength, player.getDuration());
        boolean goesOn = paused && player.getPlayWhenReady();
        paused = !player.getPlayWhenReady();
        if (isNew || paused || goesOn) {
            adSince = SystemClock.elapsedRealtime();
        }
        // Until Hotstar has loaded the list of ads, it says that there is only one.
        boolean moreAds = slow && !isLast();
        if (begins || moreAds) {
            slow = false;
            setSoundAndPicture(false);
        }
        if (!slow && (isNew || moreAds || goesOn)) {
            ask();
        }
        handler.removeCallbacks(end);
        long length = player.getDuration();
        if (!closed && !slow && isLast() && length != C.TIME_UNSET && player.isPlaying()) {
            long left = length - TAIL - player.getCurrentPosition();
            handler.postDelayed(end, (long) Math.max(0, left / FAST));
        }
    }

    /** How many ads the break has, as far as Hotstar knows. */
    private int count() {
        Timeline timeline = player.getCurrentTimeline();
        return timeline.isEmpty() ? 1
                : timeline.getPeriod(player.getCurrentPeriodIndex(), new Timeline.Period())
                        .getAdCountInAdGroup(player.getCurrentAdGroupIndex());
    }

    private boolean isLast() {
        return player.getCurrentAdIndexInAdGroup() >= count() - 1;
    }

    private void ask() {
        handler.removeCallbacks(askAgain);
        if (paused) {
            return;
        }
        // Without sound and picture, the player only knows where an ad ends if the ad says so.
        boolean noEnd = player.isPlaying() && player.getDuration() == C.TIME_UNSET;
        endless = noEnd ? endless + 1 : 0;
        long time = SystemClock.elapsedRealtime() - adSince;
        if (endless > 5 || time > PATIENCE + Math.max(0, player.getDuration()) / 8) {
            fail("the ad doesn't end");
            return;
        }
        asked = asked == FAST ? ALSO_FAST : FAST;
        player.setPlaybackSpeed(asked);
        handler.postDelayed(askAgain, AGAIN);
    }

    private void slowDown() {
        owner.log("back to normal at " + player.getCurrentPosition() + " ms");
        slow = true;
        slowSince = SystemClock.elapsedRealtime();
        backToNormal();
    }

    /** The movie goes on. */
    private void finish() {
        inBreak = false;
        owner.log("the movie goes on at " + player.getCurrentPosition() + " ms");
        // If this app or the TV was too busy, the movie has started fast, without sound and picture.
        boolean late = !slow || SystemClock.elapsedRealtime() - slowSince < TAIL / 2;
        if (!slow) {
            backToNormal();
        }
        if (late) {
            goBack();
        }
        settings.edit().remove(MOVIE_AT).apply();
        long took = SystemClock.elapsedRealtime() - breakSince;
        owner.onBreakOver(Math.max(0, adsBefore + adLength - took));
    }

    private void backToNormal() {
        handler.removeCallbacks(askAgain);
        handler.removeCallbacks(end);
        player.setPlaybackSpeed(1);
        setSoundAndPicture(true);
    }

    /** Jumps back to where the ads interrupted the movie. */
    private void goBack() {
        long movieAt = settings.getLong(MOVIE_AT, Long.MAX_VALUE);
        if (player.getCurrentPosition() > movieAt) {
            owner.log("jump back to " + movieAt + " ms");
            player.seekTo(movieAt);
        }
    }

    private boolean isBlind() {
        TrackSelectionParameters now = player.getTrackSelectionParameters();
        return now.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO)
                || now.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO);
    }

    /** Changes only this, so the language and quality that you chose in Hotstar stay the same. */
    private void setSoundAndPicture(boolean on) {
        TrackSelectionParameters now = player.getTrackSelectionParameters();
        player.setTrackSelectionParameters(now.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !on)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on)
                .build());
    }
}
