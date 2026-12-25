package app.fastads;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A pretend Hotstar that plays a movie with ads in it and behaves as described in AdLogic. Time only
 * moves when step() is called. "claimed" is the speed it reports, "real" the one it plays at.
 */
final class FakeHotstar {
    interface Listener {
        void onReport(AdLogic.Report report);

        void onLength(long length);
    }

    static final long MOVIE = 9_881_862;

    // How this one behaves. The defaults are close to the TV.
    boolean undecoded; // whether the TV gets the movie's sound undecoded
    long queue = 400; // how much sound it queues
    double decoding = 9; // how many times faster than normal it can fill the queue
    long loading = 200; // how long it loads between two clips
    long lengthDelay = 60; // how long after an ad starts it reports the length
    boolean firstLength; // whether it does that for the first ad, too
    long loadedFirst = 28_000; // how much of an ad is loaded when it starts
    double download = 5; // how many times faster than normal the rest arrives
    long imprecision = 10; // how old a position can be when it's reported

    long now;
    boolean inAd;
    boolean blind; // whether the sound and picture are switched off, as AdRunner does it
    boolean playing = true;
    float claimed = 1;
    double real = 1;
    double position;
    int clip;

    private final long[] ads;
    private final Listener listener;
    private final Random random = new Random(1);
    private final List<Object[]> requests = new ArrayList<>(); // {time, action}
    private final List<Object[]> events = new ArrayList<>();
    private final ArrayDeque<double[]> sound = new ArrayDeque<>(); // {length in the clip, speed}
    private long reported = MOVIE; // the length it has reported last
    private boolean load;
    private boolean starved; // whether it loads because nothing arrived
    private long length = MOVIE;
    private double loaded = MOVIE;
    private double written; // how far the clip is queued
    private double queued; // how long the queue plays
    private float clock = 1; // the speed for what gets queued next
    private double decodedAt = 1; // the speed of the last decoded sound

    // An undecoded movie: where its sound is, its clock, and when the requests set the clock right.
    private double truth;
    private double wrong;
    private final ArrayDeque<Long> corrections = new ArrayDeque<>();

    private long busyUntil;
    private long offlineUntil;
    private long nextReport;
    private AdLogic.Report lastReport;

    /** Plays the end of a part of the movie, then the ads, then the next part. An ad of 0 ms stands
     * for 8 seconds of the movie between two ad breaks. */
    FakeHotstar(long now, long untilAds, long[] ads, Listener listener) {
        this.now = now;
        this.ads = ads;
        this.listener = listener;
        position = written = truth = wrong = 3_000_000 - untilAds;
        length = 3_000_000;
        lastReport = state();
    }

    long length() {
        return reported;
    }

    /** Whether all ads are over. */
    boolean isDone() {
        return clip > ads.length;
    }

    /** How much of the ad or movie is left. */
    double left() {
        return length - position;
    }

    /** Whether the movie doesn't play as it should: too fast, or with the picture ahead of the sound. */
    boolean disturbed() {
        return !inAd && playing && (undecoded ? position - truth > 1000 : real > 1.05);
    }

    /** What Android tells an app that has just started: the last report, moved on by the claimed speed. */
    AdLogic.Report guess() {
        double moved = lastReport.speed * (now - lastReport.at);
        return new AdLogic.Report(lastReport.playing, lastReport.loading, lastReport.canSeek,
                (long) (lastReport.position + moved), lastReport.loaded, lastReport.speed, now);
    }

    private AdLogic.Report state() {
        double moved = playing ? claimed * imprecision * random.nextDouble() : 0;
        return new AdLogic.Report(playing, load, !inAd, (long) (position + moved),
                inAd ? (long) loaded : (long) position + 50_000, playing ? claimed : 0, now);
    }

    void setSpeed(float speed, long delay) {
        requests.add(new Object[] {now + delay, (Runnable) () -> {
            if (speed != claimed) {
                claimed = speed;
                clock = speed;
                report();
                if (!inAd && undecoded) {
                    corrections.add(now + queue);
                    after(10 + random.nextInt(50), this::giveUpSpeed);
                }
            }
        }});
    }

    /** What AdRunner asks for: a speed, with or without sound and picture. */
    void run(float speed, boolean withoutSound) {
        requests.add(new Object[] {now, (Runnable) () -> {
            claimed = clock = speed;
            blind = withoutSound;
            report();
        }});
    }

    void seekTo(long target, long delay) {
        requests.add(new Object[] {now + delay, (Runnable) () -> {
            playing = false;
            load = true;
            sound.clear();
            queued = 0;
            position = written = truth = wrong = target;
            corrections.clear();
            report();
            after(300, this::play);
        }});
    }

    /** Pauses at a position. A few seconds later, someone closes the movie and opens it again. */
    void pauseAt(long target, long delay) {
        requests.add(new Object[] {now + delay, (Runnable) () -> {
            playing = load = false;
            events.clear();
            sound.clear();
            queued = 0;
            position = written = truth = wrong = target;
            corrections.clear();
            report();
            after(5000, () -> {
                claimed = clock = 1;
                decodedAt = 1;
                play();
            });
        }});
    }

    void setPaused(boolean paused) {
        if (!load && playing == paused) {
            playing = !paused;
            report();
        }
    }

    /** Nothing arrives from the internet for a while. */
    void goOffline(long time) {
        offlineUntil = now + time;
        loaded = inAd ? Math.min(loaded, written + 500) : loaded;
    }

    /** The app has other things to do for a while. The sound plays on. */
    void beBusy(long time) {
        busyUntil = Math.max(busyUntil, now + time);
    }

    void step(long time) {
        now += time;
        runDue(events);
        if (now >= busyUntil) {
            runDue(requests);
        }
        if (inAd && now >= offlineUntil) {
            loaded = Math.min(length, loaded + download * time);
        }
        if (starved && loaded >= Math.min(length, written + 1000)) {
            play();
        }
        if (!playing) {
            return;
        }
        if (!inAd && undecoded) {
            playUndecoded(time);
            return;
        }
        if (blind) { // so there is nothing to wait for
            real = clock;
            position = written = Math.min(length, position + clock * time);
            sound.clear();
            queued = 0;
        }
        for (double budget = blind ? 0 : decoding * time; budget > 0 && queued < queue; budget -= 10) {
            double part = Math.min(Math.min(10, budget), (inAd ? Math.min(length, loaded) : length) - written);
            if (part <= 0) {
                break;
            }
            decodedAt = clock;
            sound.add(new double[] {part, clock});
            queued += part / clock;
            written += part;
        }
        double left = time;
        while (left > 0 && !sound.isEmpty()) {
            double[] first = sound.peek();
            double part = Math.min(first[0], left * first[1]);
            real = first[1];
            position += part;
            queued -= part / real;
            left -= part / real;
            first[0] -= part;
            if (first[0] < 1e-6) {
                sound.remove();
            }
        }
        if (sound.isEmpty() && written >= length) {
            nextClip();
        } else if (sound.isEmpty() && inAd && loaded <= written && !blind) {
            playing = false;
            load = starved = true;
            report();
        } else if (now >= nextReport) {
            report();
        }
    }

    /** The sound plays at normal speed, but the position follows the clock. */
    private void playUndecoded(long time) {
        truth += time;
        wrong += time * (corrections.isEmpty() ? decodedAt : 1);
        if (!corrections.isEmpty() && now >= corrections.peek()) {
            corrections.remove();
            wrong = truth;
        }
        double before = position;
        position = Math.max(position, wrong);
        real = Math.round((position - before) / time * 1000) / 1000.0;
        if (position >= length) {
            nextClip();
        } else if (now >= nextReport) {
            report();
        }
    }

    private void nextClip() {
        boolean wasInAd = inAd;
        inAd = clip < ads.length && ads[clip] > 0;
        length = inAd ? ads[clip] : clip < ads.length ? 3_008_000 : MOVIE;
        loaded = Math.min(length, loadedFirst);
        position = written = truth = wrong = inAd ? 20 : 3_000_019;
        corrections.clear();
        clock = inAd ? 1 : claimed;
        clip++;
        sound.clear();
        queued = 0;
        real = 1;
        boolean hasLength = !inAd || wasInAd || firstLength;
        if (loading == 0) {
            report();
        } else {
            playing = false;
            load = true;
            report();
            after(loading, this::play);
        }
        if (hasLength) {
            after(loading + lengthDelay, () -> {
                clock = inAd ? 1 : clock; // it starts over with new information
                reported = inAd ? length : MOVIE;
                listener.onLength(reported);
            });
        }
        if (!inAd && undecoded) {
            after(loading + 60, this::giveUpSpeed);
        }
    }

    private void play() {
        load = starved = false;
        playing = true;
        report();
    }

    private void giveUpSpeed() {
        if (claimed != 1) {
            claimed = 1;
            clock = 1;
            report();
        }
    }

    private void report() {
        if (now < busyUntil) {
            nextReport = busyUntil;
            return;
        }
        nextReport = now + 3000;
        lastReport = state();
        listener.onReport(lastReport);
    }

    private void after(long delay, Runnable action) {
        events.add(new Object[] {now + delay, action});
    }

    private void runDue(List<Object[]> list) {
        for (int i = 0; i < list.size(); i++) {
            if ((long) list.get(i)[0] <= now) {
                ((Runnable) list.remove(i)[1]).run();
                i = -1; // the list may have changed
            }
        }
    }
}
