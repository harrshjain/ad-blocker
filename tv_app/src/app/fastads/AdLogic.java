package app.fastads;

/**
 * Decides when to speed up, slow down and mute. There is no Android code in here, so build.sh can
 * test it against a simulated Hotstar.
 *
 * <p>{@link AdRunner} is faster. Where Hotstar allows that one, this class only mutes the ads and
 * makes sure that the movie runs at normal speed.
 *
 * <p>Hotstar plays with Google's media3 library (version 1.7.1 in December 2026). Its source code
 * and the log of a Sony TV show how it behaves:
 *
 * <ul>
 *   <li>During an ad it doesn't allow seeking. It reports an ad's length soon after the start, but
 *       not for the first ad in the middle of a movie. It always says how much it has loaded.
 *   <li>It ignores a request for the speed it claims to have. Any other request makes it report its
 *       position. Without requests it does that every 3 seconds.
 *   <li>Every ad starts at normal speed, and can fall back to that later, whatever speed it claims.
 *   <li>A new speed is for the sound that it queues from then on. The queue holds up to 0.75
 *       seconds, and that can be 6 seconds of an ad at 8x. But if the TV is too slow for 8x, the
 *       queue stays empty. The Sony gets to about 5x.
 *   <li>A movie starts at the claimed speed, and does what we ask. But if the TV plays the movie's
 *       sound undecoded, as it can with Dolby, the movie is stuck at the speed of the last sound of
 *       the ad before it, while it claims normal speed. Every request sets its clock right, but
 *       only until the sound that was queued at that moment has played.
 * </ul>
 */
final class AdLogic {
    /** The most that the player can do with sound. */
    static final int FAST = 8;

    /** As good as 8x and 1x. The player only reacts to a request for another speed than before. */
    private static final float ALSO_FAST = 7.999f;
    private static final float ALSO_NORMAL = 1.00001f;
    private static final float NEARLY_NORMAL = 1.00002f;

    /** Anything longer than this isn't an ad. All times and positions are in milliseconds. */
    private static final long LONGEST_AD = 180_000;

    /** Speeding up isn't worth it for less than this. */
    private static final long WORTH_IT = 1600;

    /** How often to look where an ad is while it's fast. */
    private static final long LOOK = 1000;

    /** How long the player and the TV may take to follow a request. More than this is rare. */
    private static final long REACTION = 200;

    enum Timer { SPEED, SOUND, HOLD }

    /** Everything this class does to the outside world. */
    interface Outside {
        /** The time, on the same clock as {@link Report#at}. */
        long now();

        void setSpeed(float speed);

        void seekTo(long position);

        /** Pauses a movie that can't get back to normal speed, and says that it must be reopened. */
        void giveUp(long position);

        /** Whether the TV may get the movie's sound undecoded. */
        boolean mayBeUndecoded();

        /** How much sound the player can queue. */
        long queue();

        void setMuted(boolean muted);

        /** Runs something later. Replaces what this timer was set to before. */
        void start(Timer timer, long delay, Runnable action);

        void stop(Timer timer);

        void log(String line);
    }

    /** What the player says at one moment. The speed may not be the real one. */
    static final class Report {
        final boolean playing;
        final boolean loading;
        final boolean canSeek;
        final long position;
        final long loaded; // the position up to which it has been downloaded
        final float speed;
        final long at;

        Report(boolean playing, boolean loading, boolean canSeek, long position, long loaded,
                float speed, long at) {
            this.playing = playing;
            this.loading = loading;
            this.canSeek = canSeek;
            this.position = position;
            this.loaded = loaded;
            this.speed = speed;
            this.at = at;
        }
    }

    private final Outside outside;

    private Report last;
    private boolean guessed; // whether the position in the last report is only Android's estimate
    private long length;
    private float asked = 1; // the speed we asked for last
    private boolean onlyMute; // whether AdRunner speeds up the ads

    // About the clip that plays now: one ad, or the movie between two ad breaks.
    private boolean lengthIsNew; // whether its length has been reported
    private boolean interrupts; // whether it's part of an ad break in the middle of a movie
    private boolean fast;
    private long fastSince;
    private boolean wasFast; // whether it has been fast at all
    private long normalSince; // when it reported normal speed (again), or -1

    // About the real speed of fast ads.
    private boolean tooSlow; // whether the TV can't keep up with 8x
    private Report measureFrom;

    // About the movie's real speed.
    private Report checkFrom;
    private double rate;
    private long goodUntil; // the last position that was reached at normal speed
    private boolean jumped; // whether we jumped back because it raced
    private int holds; // how often we asked a stuck movie for normal speed, or -1
    private boolean stuck; // whether we know that it doesn't keep the speed we ask for

    AdLogic(Outside outside) {
        this.outside = outside;
    }

    /** The player reported its state. */
    void onReport(Report report) {
        Report before = last;
        last = report;
        boolean fromStart = report.position < 1500;
        if (before == null || before.canSeek != report.canSeek || (!report.canSeek && !guessed
                && fromStart && report.position < before.position - 1000)) {
            boolean wasMovie = before != null && before.canSeek && length > LONGEST_AD
                    && (before.playing || before.loading);
            interrupts = !report.canSeek && fromStart && (wasMovie || interrupts);
            startClip();
        }
        guessed = before == null;
        wasFast |= report.speed > 2;
        if (!report.playing || report.speed > 2) {
            normalSince = -1;
        } else if (normalSince < 0) {
            normalSince = report.at;
        }
        // While we hold a movie, it can only claim 1x if it didn't keep the speed we asked for.
        stuck |= holds > 0 && report.speed == 1 && before.speed > 1 && before.speed < 1.001;
        update();
    }

    /** The player reported how long the ad or movie is. */
    void onLength(long newLength) {
        length = newLength;
        lengthIsNew = true;
        if (last != null) {
            boolean alreadyFast = fast;
            update();
            if (alreadyFast && fast) {
                look(); // because with the length, the ad falls back to normal speed
            }
        }
    }

    /** Leaves the ads' speed to {@link AdRunner}, or takes care of it again. */
    void onlyMute(boolean only) {
        onlyMute = only;
        if (only) {
            outside.stop(Timer.SPEED);
            fast = false;
            asked = 1;
        } else if (last != null) {
            update();
        }
    }

    /** Playback is gone, or the app was turned off. */
    void stop() {
        for (Timer timer : Timer.values()) {
            outside.stop(timer);
        }
        if (asked != 1) {
            ask(1);
        }
        outside.setMuted(false);
        last = null;
        length = 0;
        interrupts = false;
        fast = false;
        onlyMute = false;
    }

    private void startClip() {
        // If an ad's last sound was queued before the ad slowed down, the movie after it is stuck.
        // With AdRunner that can't happen, because a fast ad has no sound.
        boolean late = fast || (wasFast && (normalSince < 0
                || last.at - normalSince < outside.queue() + REACTION));
        holds = last.canSeek && late && !onlyMute && outside.mayBeUndecoded() ? 0 : -1;
        stuck = false;
        wasFast = false;
        if (asked != 1) {
            slowDown();
        }
        outside.stop(Timer.SPEED);
        outside.stop(Timer.HOLD);
        lengthIsNew = false;
        checkFrom = null;
        rate = 0;
        goodUntil = last.position;
        jumped = false;
    }

    private void update() {
        boolean ad = isAd();
        boolean quiet = ad && (last.playing || last.loading);
        outside.setMuted(quiet);
        if (quiet) { // and if the reports stop, the sound comes back
            outside.start(Timer.SOUND, 15_000, () -> outside.setMuted(false));
        } else {
            outside.stop(Timer.SOUND);
        }
        if (last.speed > 2 && !fast && holds < 0 && !onlyMute) {
            ask(1); // it's left over from before, because nobody else asks for more than 2x
        }
        if (last.canSeek) {
            checkMovie();
        } else if (onlyMute) {
            return;
        } else if (!last.playing) {
            outside.stop(Timer.SPEED); // the position stands still
            measureFrom = null;
        } else if (guessed) {
            return; // we came in halfway, so wait for a real position
        } else if (fast && ad) {
            measure();
            planSlowDown();
        } else if (fast) {
            slowDown();
        } else if (ad && left() - (outside.now() - last.at) >= WORTH_IT) {
            fast = true;
            fastSince = outside.now();
            measureFrom = null;
            outside.log("ad of " + end() + " ms: fast from " + last.position + " ms");
            ask(last.speed == FAST ? ALSO_FAST : FAST);
            planSlowDown();
        } else if (ad && lengthIsNew && length - margin() - last.position >= WORTH_IT) {
            outside.start(Timer.SPEED, 500, this::askNormal); // to hear whether more has loaded
        }
    }

    private boolean isAd() {
        boolean adLength = length > 0 && length <= LONGEST_AD;
        boolean unknown = interrupts && !lengthIsNew && last.loaded <= LONGEST_AD;
        return !last.canSeek && (adLength || unknown);
    }

    /** The end of the ad, or of what has been loaded so far. */
    private long end() {
        boolean loadedIsUnknown = last.loaded <= last.position;
        return lengthIsNew && loadedIsUnknown ? length : Math.min(length, last.loaded);
    }

    /** How much of the ad must be left when we ask for normal speed again. */
    private long margin() {
        if (outside.mayBeUndecoded()) { // if we're late, the movie is stuck
            return FAST * ((tooSlow ? 0 : outside.queue()) + REACTION);
        }
        return tooSlow ? 1000 : 2000; // if we're late, the movie is fast until it gets our request
    }

    /** How far the ad could still go at 8x when it sent its last report. */
    private long left() {
        return end() - margin() - last.position;
    }

    /** Finds out how fast the ad really is, once it had the time to get there. */
    private void measure() {
        long time = measureFrom == null ? 0 : last.at - measureFrom.at;
        if (measureFrom == null && last.at - fastSince >= 500) {
            measureFrom = last;
        } else if (time >= 400) {
            tooSlow = last.position - measureFrom.position < 7 * time;
            measureFrom = last;
        }
    }

    /** The time until the ad has to slow down, if it really runs at 8x since the last report. */
    private long timeLeft() {
        return left() / FAST - (outside.now() - last.at);
    }

    private void planSlowDown() {
        if (timeLeft() > 30) {
            outside.start(Timer.SPEED, Math.min(timeLeft(), LOOK), this::look);
        } else if (outside.now() - last.at > 50) {
            look(); // it could be there by now, but it may have been slower
        } else {
            slowDown();
        }
    }

    /** Asks the fast ad where it is. This also speeds it up again if it fell back. */
    private void look() {
        ask(last.speed == FAST ? ALSO_FAST : FAST);
        outside.start(Timer.SPEED, Math.max(100, timeLeft()), this::slowDown); // if it doesn't answer
    }

    private void slowDown() {
        fast = false;
        outside.stop(Timer.SPEED);
        ask(1);
    }

    /** Asks for normal speed in a way that the player always reacts to. */
    private void askNormal() {
        ask(asked == ALSO_NORMAL ? NEARLY_NORMAL : ALSO_NORMAL);
    }

    private void ask(float speed) {
        asked = speed;
        outside.setSpeed(speed);
    }

    /** Compares positions to see whether the movie races, whatever speed it claims. */
    private void checkMovie() {
        if (!last.playing || guessed) {
            checkFrom = null;
            rate = 0;
            outside.stop(Timer.HOLD);
            if (asked != 1) {
                ask(1);
            }
            return;
        }
        if (checkFrom == null) {
            checkFrom = last;
            if (holds >= 0) {
                hold();
            }
            return;
        }
        long time = last.at - checkFrom.at;
        if (time < 1000) {
            return;
        }
        double before = rate;
        rate = (double) (last.position - checkFrom.position) / time;
        checkFrom = last;
        if (rate < (last.speed > 2 ? 1 : last.speed) + 0.5) {
            goodUntil = last.position;
        } else if (Math.abs(rate - before) < 0.5) { // twice the same, so nobody is skipping ahead
            outside.log("the movie runs at " + Math.round(rate * 10) / 10.0 + "x");
            if (jumped) {
                outside.giveUp(goodUntil);
            } else {
                jumped = true;
                outside.seekTo(goodUntil);
                holds = 0;
                hold();
            }
        }
    }

    /** Keeps a stuck movie at normal speed until the next ad, by asking for it all the time. */
    private void hold() {
        if (holds == 5 && !stuck) { // it does what we ask, so all is well
            holds = -1;
            ask(1);
            return;
        }
        if (holds == 5) {
            outside.log("the movie doesn't keep its speed, so hold it");
        }
        holds++;
        askNormal();
        outside.start(Timer.HOLD, 100, this::hold);
    }
}
