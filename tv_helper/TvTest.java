import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Runs on the TV through adb, so nothing gets installed. Asks one app that is playing to speed up
 * for up to 3 seconds and, if it refuses, can ask it to jump 10 seconds ahead. Prints everything the
 * app reports as one JSON object per line, for tv_test.py to read.
 *
 * <p>Usage: app_process / TvTest SPEED APP [jump]
 *
 * <p>Seeing other apps' playback controls takes notification access on Android 9, so tv_test.py
 * grants it to com.android.shell/TvTest first and takes it away afterwards.
 */
public final class TvTest {
    /** How Google's media library takes a speed change on TVs older than Android 10. */
    private static final String SPEED_ACTION =
            "android.support.v4.media.session.action.SET_PLAYBACK_SPEED";
    private static final String SPEED_ARGUMENT =
            "android.support.v4.media.session.action.ARGUMENT_PLAYBACK_SPEED";

    /** The highest speed the app has reported since it was last asked to speed up. */
    private static volatile float fastest;

    /** The app's latest report, exactly as it sent it. */
    private static volatile PlaybackState latest;

    public static void main(String[] args) {
        int status = 1;
        try {
            run(Float.parseFloat(args[0]), args[1], args.length > 2);
            status = 0;
        } catch (Throwable problem) {
            problem.printStackTrace();
        }
        System.exit(status);
    }

    private static void run(float speed, String app, boolean jump) throws Exception {
        Looper.prepareMainLooper();
        Context context = new ShellContext(systemContext());
        print("tv", new JSONObject()
                .put("brand", Build.BRAND)
                .put("model", Build.MODEL)
                .put("android", Build.VERSION.RELEASE)
                .put("api", Build.VERSION.SDK_INT));

        MediaSessionManager manager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        ComponentName me = new ComponentName(context, TvTest.class);
        MediaController player = null;
        for (MediaController session : manager.getActiveSessions(me)) {
            PlaybackState state = session.getPlaybackState();
            boolean playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
            boolean chosen = playing && player == null && app.equals(session.getPackageName());
            if (chosen) {
                player = new MediaController(context, session.getSessionToken());
            }
            print("session", describe(state)
                    .put("app", session.getPackageName())
                    .put("chosen", chosen)
                    .put("about", describe(session.getMetadata())));
        }
        if (player != null) {
            test(player, speed, jump);
        }
        print("done", new JSONObject());
    }

    private static void test(MediaController player, float speed, boolean jump) throws Exception {
        HandlerThread updates = new HandlerThread("updates");
        updates.start();
        player.registerCallback(new MediaController.Callback() {
            @Override
            public void onPlaybackStateChanged(PlaybackState state) {
                latest = state;
                fastest = state == null ? fastest : Math.max(fastest, state.getPlaybackSpeed());
                print("update", describe(state));
            }

            @Override
            public void onMetadataChanged(MediaMetadata metadata) {
                print("about", describe(metadata));
            }
        }, new Handler(updates.getLooper()));

        for (boolean custom : Build.VERSION.SDK_INT >= 29 ? new boolean[] {false, true} : new boolean[] {true}) {
            long time = safeTime(player, speed);
            if (time < 500) {
                print("too_late", new JSONObject());
                return;
            }
            if (trySpeed(player, speed, time, custom)) {
                return;
            }
        }
        if (jump) {
            tryJump(player);
        }
    }

    /**
     * How long the app may run fast: 3 seconds, or less if the ad would end sooner. When an ad ends
     * while it's fast, the movie after it can stay fast, even though the app reports normal speed.
     */
    private static long safeTime(MediaController player, float speed) {
        MediaMetadata about = player.getMetadata();
        PlaybackState state = player.getPlaybackState();
        long length = about == null ? 0 : about.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (state == null || length <= 0) {
            return 3000; // the app doesn't say how long this is
        }
        return Math.min(3000, (long) ((length - state.getPosition() - 2000) / speed));
    }

    /** Speeds the app up for a moment and always puts it back. Returns whether it went along. */
    private static boolean trySpeed(MediaController player, float speed, long time, boolean custom)
            throws Exception {
        PlaybackState before = player.getPlaybackState();
        float usual = before == null ? 1 : Math.max(1, before.getPlaybackSpeed());
        boolean faster = false;
        fastest = 0;
        try {
            sendSpeed(player, speed, custom);
            Thread.sleep(Math.min(time, 1500));
            faster = fastest > usual + 0.05f;
            if (faster) {
                Thread.sleep(time - Math.min(time, 1500));
            }
        } finally {
            backToNormal(player, custom);
        }
        print("speed", new JSONObject().put("custom", custom).put("worked", faster));
        if (faster) {
            print("normal", new JSONObject().put("measured", checkNormal(player, custom)));
        }
        return faster;
    }

    /** Asks for another speed first, because an app that thinks it is at normal speed ignores that. */
    private static void backToNormal(MediaController player, boolean custom) throws Exception {
        sendSpeed(player, 1.01f, custom);
        Thread.sleep(200);
        sendSpeed(player, 1, custom);
        Thread.sleep(200);
    }

    /**
     * Works out the real speed from the positions the app reports, because the speed it reports can
     * be wrong. Puts it back again until it's right. Returns 0 if the positions don't tell.
     */
    private static double checkNormal(MediaController player, boolean custom) throws Exception {
        double real = 0;
        for (int attempt = 0; attempt < 4; attempt++) {
            PlaybackState start = latest;
            Thread.sleep(2500);
            backToNormal(player, custom); // this also makes the app report its position
            PlaybackState end = latest;
            if (start == null || end == null) {
                continue;
            }
            long time = end.getLastPositionUpdateTime() - start.getLastPositionUpdateTime();
            double speed = time > 0 ? (double) (end.getPosition() - start.getPosition()) / time : 0;
            if (speed > 0.2 && speed < 20) { // anything else means another ad or the movie started
                real = speed;
                if (Math.abs(real - 1) < 0.15) {
                    break;
                }
            }
        }
        return real;
    }

    private static void sendSpeed(MediaController player, float speed, boolean custom)
            throws JSONException {
        print("send", new JSONObject().put("speed", speed).put("custom", custom));
        if (custom) {
            Bundle extras = new Bundle();
            extras.putFloat(SPEED_ARGUMENT, speed);
            player.getTransportControls().sendCustomAction(SPEED_ACTION, extras);
        } else {
            player.getTransportControls().setPlaybackSpeed(speed);
        }
    }

    private static void tryJump(MediaController player) throws Exception {
        PlaybackState before = player.getPlaybackState();
        if (before == null || before.getPosition() < 0) {
            return; // without a known position, a jump could land anywhere in the movie
        }
        long target = before.getPosition() + 10000;
        print("send", new JSONObject().put("jump", target).put("position", before.getPosition()));
        player.getTransportControls().seekTo(target);
        Thread.sleep(2000); // time for the app to report where it ended up
    }

    private static JSONObject describe(PlaybackState state) {
        JSONObject out = new JSONObject();
        if (state == null) {
            return out;
        }
        try {
            JSONArray custom = new JSONArray();
            for (PlaybackState.CustomAction action : state.getCustomActions()) {
                custom.put(action.getAction());
            }
            return out.put("state", state.getState())
                    .put("position", state.getPosition())
                    .put("speed", state.getPlaybackSpeed())
                    .put("updated", state.getLastPositionUpdateTime())
                    .put("actions", state.getActions())
                    .put("custom_actions", custom);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Title, duration and whatever else the app publishes about what is playing. */
    private static JSONObject describe(MediaMetadata metadata) {
        JSONObject out = new JSONObject();
        if (metadata == null) {
            return out;
        }
        try {
            for (String key : metadata.keySet()) {
                CharSequence text = metadata.getText(key);
                long number = text == null ? metadata.getLong(key) : 0;
                if (text != null) {
                    out.put(key, text.toString());
                } else if (number != 0) {
                    out.put(key, number);
                }
            }
            return out;
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static synchronized void print(String event, JSONObject details) {
        try {
            System.out.println(details.put("event", event).put("at", SystemClock.elapsedRealtime()));
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Gets a system context without being an installed app, the way scrcpy does. */
    private static Context systemContext() throws ReflectiveOperationException {
        Class<?> type = Class.forName("android.app.ActivityThread");
        Constructor<?> constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object thread = constructor.newInstance();
        Field current = type.getDeclaredField("sCurrentActivityThread");
        current.setAccessible(true);
        current.set(null, thread);
        Field system = type.getDeclaredField("mSystemThread");
        system.setAccessible(true);
        system.setBoolean(thread, true);
        return (Context) type.getDeclaredMethod("getSystemContext").invoke(thread);
    }

    /** adb runs commands as Android's "shell" user, so this names that user's package. */
    private static final class ShellContext extends ContextWrapper {
        ShellContext(Context base) {
            super(base);
        }

        @Override
        public String getPackageName() {
            return "com.android.shell";
        }

        @Override
        public String getOpPackageName() {
            return "com.android.shell";
        }
    }
}
