package app.fastads;

import android.media.session.PlaybackState;

/**
 * Decides what Prime Video gets from its servers. This only uses numbers from Android, no code, so
 * build.sh can test it.
 *
 * <p>Before a movie and before every ad break, Prime Video asks its servers for a list of ads. If it
 * doesn't get one, it leaves the ads out. {@link Relay} recognizes the lists by their size, and
 * normally none gets through. But Prime Video may change one day, so there are two exceptions:
 *
 * <ul>
 *   <li>If several movies in a row don't start, or one doesn't move on, Prime Video gets everything
 *       until a movie runs.
 *   <li>If there are ads in the middle of a movie, their list wasn't recognized. From then on, Prime
 *       Video can't reach these servers at all while a movie runs. Then it can't remember where you
 *       stopped, but the breaks are gone.
 * </ul>
 *
 * <p>Seen on a Sony TV in December 2026 with version 6.24.15:
 *
 * <ul>
 *   <li>The movie comes from other servers and plays on without these. But it can't start without
 *       them, so they must be reachable again as soon as the last one is over.
 *   <li>The list is asked for 48 seconds before the break.
 *   <li>If the list arrives but the ads don't, the movie stops with an error after 45 seconds. So
 *       it doesn't help to block the ads.
 *   <li>During an ad, the player says that it's playing, but at speed 0.
 *   <li>A new movie starts with loading at position 0. When you jump, it's loading elsewhere.
 * </ul>
 */
final class PrimeLogic {
    /** What the player does. NEW is a movie that is about to start. */
    enum State { OVER, FAILED, NEW, LOADING, AD, MOVIE, PAUSED }

    /** How long a movie has to run until it counts as started, in milliseconds. */
    static final long START = 10_000;

    /** After this long without the movie moving on, Prime Video gets everything. */
    static final long STUCK = 12_000;

    /** After this many movies in a row that didn't start, too. */
    static final int FAILURES = 3;

    interface Outside {
        void setAccess(Relay.Access access);

        /** There are ads in the middle of a movie, although they should have been left out. */
        void onAds();

        /** Calls {@link #onTime} once after this delay, instead of an earlier one. */
        void wakeIn(long delay);

        void dontWake();

        void log(String line);
    }

    private final Outside outside;
    private State state = State.OVER;
    private boolean expected; // whether a new movie hasn't run yet
    private int failures; // movies in a row that didn't start
    private boolean starting; // whether the time is running that a movie needs to count as started
    private boolean started;
    private Relay.Access access = Relay.Access.NO_LISTS;
    private Relay.Access duringMovies = Relay.Access.NO_LISTS;

    PrimeLogic(Outside outside) {
        this.outside = outside;
    }

    /** Translates what Android says about the player. */
    static State read(int state, long position, float speed) {
        switch (state) {
            case PlaybackState.STATE_NONE:
            case PlaybackState.STATE_STOPPED:
                return State.OVER;
            case PlaybackState.STATE_ERROR:
                return State.FAILED;
            case PlaybackState.STATE_PLAYING:
                return speed == 0 ? State.AD : State.MOVIE;
            case PlaybackState.STATE_PAUSED:
                return State.PAUSED;
            default: // loading
                return position == 0 ? State.NEW : State.LOADING;
        }
    }

    void onState(State now) {
        if (now == state) {
            return;
        }
        State before = state;
        state = now;
        if (now == State.OVER || now == State.FAILED || now == State.NEW) {
            if (now != State.NEW && expected || now == State.FAILED && before == State.OVER) {
                failures++;
            }
            expected = now == State.NEW;
            starting = false;
            started = false;
            outside.dontWake();
            if (failures < FAILURES) {
                setAccess(Relay.Access.NO_LISTS, "no movie runs");
            } else {
                setAccess(Relay.Access.ALL, failures + " movies in a row didn't start");
            }
        } else if (started) {
            if (!isWaiting(now)) {
                outside.dontWake();
            } else if (!isWaiting(before)) {
                outside.wakeIn(STUCK);
            }
        } else if (now == State.MOVIE) {
            expected = false;
            if (!starting) {
                starting = true;
                outside.wakeIn(START);
            }
        }
    }

    void onTime() {
        if (started) {
            started = false;
            if (state == State.AD) {
                duringMovies = Relay.Access.NOTHING;
                outside.onAds();
                setAccess(Relay.Access.ALL, "there are ads in the middle of a movie");
            } else {
                setAccess(Relay.Access.ALL, "the movie doesn't move on");
            }
        } else if (starting) {
            starting = false;
            if (!isWaiting(state)) {
                started = true;
                failures = 0;
                setAccess(duringMovies, "the movie runs");
            }
        }
    }

    private static boolean isWaiting(State state) {
        return state == State.AD || state == State.LOADING;
    }

    private void setAccess(Relay.Access now, String reason) {
        if (now != access) {
            access = now;
            outside.log("Prime Video: " + reason + (now == Relay.Access.ALL ? ", so it gets everything"
                    : now == Relay.Access.NOTHING ? ", so it can't reach its servers" : ""));
            outside.setAccess(now);
        }
    }
}
