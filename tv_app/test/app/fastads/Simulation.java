package app.fastads;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

/** Plays thousands of movies with random ad breaks and checks that they run at normal speed. */
public final class Simulation implements AdLogic.Outside, FakeHotstar.Listener {
    private static final int STEP = 5;

    private final Random random;
    private final Map<AdLogic.Timer, Object[]> timers = new EnumMap<>(AdLogic.Timer.class);
    private final boolean print;
    private final FakeHotstar hotstar;
    private AdLogic logic = new AdLogic(this);
    private int lateness; // how late a timer can be
    private int delay = 10; // how long it takes until Hotstar gets a request
    private boolean muted;
    private long movieSince; // how long the movie has played since the last ad break
    private boolean runner; // whether the ads run by themselves, as with AdRunner
    private int requests; // how often the logic asked for something

    // Results, in milliseconds.
    private long adsLength;
    private long adsTook;
    private long movieRaced;
    private long movieMuted;
    private long fastAdHeard;
    private int gaveUp;

    private Simulation(long seed, long[] ads, boolean print) {
        random = new Random(seed);
        this.print = print;
        hotstar = new FakeHotstar(1_000_000, 4000, ads, this);
        for (long ad : ads) {
            adsLength += ad;
        }
    }

    public static void main(String[] args) {
        boolean more = args.length == 2 && args[0].equals("movies");
        if (args.length > 0 && !more) {
            show(args);
            return;
        }
        int movies = more ? Integer.parseInt(args[1]) : 3000;
        check("Nothing goes wrong", movies, false, false, 100, 200);
        check("The same with undecoded sound", movies, false, true, 100, 200);
        check("Pauses, slow internet, app restarts, long delays", movies, true, false, 3_000, 1_000);
        check("The same with undecoded sound", movies, true, true, 15_000, 1_000);
        checkRunner(movies);
    }

    /** While AdRunner speeds up the ads, the logic must mute them and leave everything else alone. */
    private static void checkRunner(int movies) {
        long[] heard = new long[movies];
        IntStream.range(0, movies).parallel().forEach(seed -> {
            Simulation run = random(seed, false, seed % 2 == 0, false);
            run.runner = true;
            run.logic.onlyMute(true);
            run.play(false);
            if (run.requests > 0 || run.muted || run.movieMuted > 200) {
                throw new AssertionError("the logic disturbs the runner, seed " + seed);
            }
            heard[seed] = run.fastAdHeard;
        });
        System.out.printf("With AdRunner: %d movies were left alone. Fast sound was heard for %.2f s"
                + " at most.%n", movies, Arrays.stream(heard).max().getAsLong() / 1000.0);
    }

    private static void check(String name, int movies, boolean rough, boolean undecoded,
            long mostRacing, long mostMuted) {
        long[][] results = IntStream.range(0, movies).parallel().mapToObj(seed -> {
            Simulation run = random(seed, rough, undecoded, false);
            run.play(rough);
            boolean normal = run.hotstar.claimed < 1.001 && !run.hotstar.disturbed() && !run.muted;
            return new long[] {seed, run.adsLength, run.adsTook, run.movieRaced, run.movieMuted,
                    run.fastAdHeard, normal ? 0 : 1, run.gaveUp};
        }).toArray(long[][]::new);

        long length = 0, took = 0, raced = 0, muted = 0, heard = 0, gaveUp = 0;
        long[] worst = results[0];
        List<Long> stuck = new ArrayList<>();
        for (long[] result : results) {
            length += result[1];
            took += result[2];
            raced += result[3] > 0 ? 1 : 0;
            worst = result[3] > worst[3] ? result : worst;
            muted = Math.max(muted, result[4]);
            heard = Math.max(heard, result[5]);
            gaveUp += result[7];
            if (result[6] == 1) {
                stuck.add(result[0]);
            }
        }
        System.out.printf("%s: the ads in %d movies took %.0f%% of their length. %d movies raced, for"
                        + " %.1f s at most (seed %d). %d had to be reopened. They were silent for"
                        + " %.2f s at most. Fast sound was heard for %.2f s at most.%n",
                name, movies, 100.0 * took / length, raced, worst[3] / 1000.0, worst[0], gaveUp,
                muted / 1000.0, heard / 1000.0);
        if (!stuck.isEmpty()) {
            throw new AssertionError("not back to normal at the end, seeds " + stuck);
        }
        if (worst[3] > mostRacing || muted > mostMuted) {
            throw new AssertionError("the movie was disturbed for too long");
        }
    }

    private static Simulation random(long seed, boolean rough, boolean undecoded, boolean print) {
        Random random = new Random(seed);
        long[] ads = new long[1 + random.nextInt(5)];
        for (int i = 0; i < ads.length; i++) {
            ads[i] = 5000 + random.nextInt(11) * 2500 + random.nextInt(100);
        }
        if (ads.length > 2) {
            ads[ads.length - 2] = 0; // two ad breaks
        }
        Simulation run = new Simulation(seed, ads, print);
        run.lateness = rough ? 150 : 40;
        run.delay = 1 + random.nextInt(rough ? 100 : 20);
        FakeHotstar hotstar = run.hotstar;
        hotstar.undecoded = undecoded;
        hotstar.queue = 250 + random.nextInt(rough ? 500 : 200);
        hotstar.decoding = random.nextBoolean() ? 4 + random.nextInt(3) : 9 + random.nextInt(50);
        hotstar.loading = random.nextInt(3) == 0 ? 0 : 50 + random.nextInt(rough ? 2000 : 400);
        hotstar.lengthDelay = 20 + random.nextInt(rough ? 1000 : 350);
        hotstar.firstLength = random.nextInt(5) == 0;
        hotstar.loadedFirst = random.nextInt(2) == 0 ? 40_000 : 3000 + random.nextInt(12_000);
        hotstar.download = 2 + random.nextInt(20);
        hotstar.imprecision = rough ? 100 : 20;
        return run;
    }

    private void play(boolean rough) {
        logic.onLength(hotstar.length());
        logic.onReport(hotstar.guess());
        while (movieSince < 20_000) { // and nothing disturbs the last 10 seconds
            if (rough && hotstar.inAd && random.nextInt(2000) == 0) {
                disturb();
            }
            if (movieSince < 10_000 && random.nextInt(rough && hotstar.inAd ? 500 : 2000) == 0) {
                hotstar.beBusy(random.nextInt(rough ? 600 : 100));
            }
            step();
        }
    }

    private void step() {
        boolean wasInAd = hotstar.inAd;
        hotstar.step(STEP);
        if (runner) {
            runAd();
        }
        if (hotstar.inAd && !wasInAd && random.nextInt(4) == 0) {
            hotstar.beBusy(500); // seen on the TV
        }
        for (AdLogic.Timer timer : AdLogic.Timer.values()) {
            Object[] set = timers.get(timer);
            if (set != null && (long) set[0] <= hotstar.now) {
                timers.remove(timer);
                ((Runnable) set[1]).run();
            }
        }
        if (hotstar.inAd) {
            adsTook += STEP;
            fastAdHeard += hotstar.playing && hotstar.real > 2 && !muted ? STEP : 0;
        } else if (hotstar.playing && logic != null) {
            movieSince += hotstar.isDone() ? STEP : 0;
            movieRaced += hotstar.disturbed() ? STEP : 0;
            movieMuted += muted ? STEP : 0;
        }
    }

    /** Does what AdRunner does, but at the end of every ad instead of only the last one. */
    private void runAd() {
        boolean fast = hotstar.inAd && hotstar.left() > 1500;
        if (fast && hotstar.now % 200 < STEP) {
            hotstar.run(hotstar.claimed == 16 ? 15.99f : 16, true);
        } else if (!fast && hotstar.blind) {
            hotstar.run(1, false);
        }
    }

    private void disturb() {
        int kind = random.nextInt(3);
        int time = 100 + random.nextInt(6000);
        log(new String[] {"-- paused", "-- internet stalls", "-- app restarts"}[kind] + " for " + time);
        if (kind == 1) {
            hotstar.goOffline(time);
            return;
        }
        if (kind == 0) {
            hotstar.setPaused(true);
        } else {
            timers.clear();
            logic = null;
        }
        for (int i = 0; i < time; i += STEP) {
            step();
        }
        if (kind == 0) {
            hotstar.setPaused(false);
        } else {
            logic = new AdLogic(this);
            logic.onLength(hotstar.length());
            logic.onReport(hotstar.guess());
        }
    }

    /** Prints one ad break: either "seed" and a number (or "undecoded" instead), or lengths of ads. */
    private static void show(String[] args) {
        Simulation run;
        boolean random = args[0].equals("seed") || args[0].equals("undecoded");
        if (random) {
            run = random(Long.parseLong(args[1]), args.length == 2, args[0].equals("undecoded"), true);
        } else {
            long[] ads = new long[args.length];
            for (int i = 0; i < ads.length; i++) {
                ads[i] = Long.parseLong(args[i]);
            }
            run = new Simulation(0, ads, true);
        }
        run.play(random && args.length == 2);
        System.out.printf("ads of %d ms took %d ms, movie raced for %d ms%n",
                run.adsLength, run.adsTook, run.movieRaced);
    }

    @Override
    public void onReport(AdLogic.Report report) {
        log("report: " + (report.playing ? "playing" : report.loading ? "loading" : "paused") + " at "
                + report.position + " of " + report.loaded + (report.canSeek ? " in the movie" : " in an ad")
                + ", claims " + report.speed + ", really " + hotstar.real + " at " + (long) hotstar.position);
        if (logic != null) {
            logic.onReport(report);
        }
    }

    @Override
    public void onLength(long length) {
        log("length: " + length);
        if (logic != null) {
            logic.onLength(length);
        }
    }

    @Override
    public long now() {
        return hotstar.now;
    }

    @Override
    public void setSpeed(float speed) {
        log("  ask for " + speed);
        requests++;
        hotstar.setSpeed(speed, delay);
    }

    @Override
    public void seekTo(long position) {
        log("  jump to " + position);
        requests++;
        hotstar.seekTo(position, delay);
    }

    @Override
    public void giveUp(long position) {
        log("  give up at " + position);
        gaveUp++;
        hotstar.pauseAt(position, delay);
    }

    @Override
    public boolean mayBeUndecoded() {
        return hotstar.undecoded;
    }

    @Override
    public long queue() {
        return hotstar.queue;
    }

    @Override
    public void setMuted(boolean on) {
        if (muted != on) {
            log(on ? "  mute" : "  unmute");
            muted = on;
        }
    }

    @Override
    public void start(AdLogic.Timer timer, long delay, Runnable action) {
        long late = lateness == 0 ? 0 : random.nextInt(lateness);
        timers.put(timer, new Object[] {hotstar.now + delay + late, action});
    }

    @Override
    public void stop(AdLogic.Timer timer) {
        timers.remove(timer);
    }

    @Override
    public void log(String line) {
        if (print) {
            System.out.printf("%8.3f %s%n", (hotstar.now - 1_000_000) / 1000.0, line);
        }
    }
}
