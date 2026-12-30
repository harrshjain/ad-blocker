package app.fastads;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.util.Log;
import android.widget.Toast;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Connects {@link AdLogic} to the Hotstar app through Android's media controls, the ones a remote or
 * headset uses. And starts an {@link AdRunner} for every movie, which uses the player's own controls.
 * Also starts {@link PrimeGate}, and finds the player that a {@link PrimePlayer} follows.
 *
 * <p>Android only shows other apps' playback to a notification listener, and keeps that running in
 * the background. This one ignores all notifications.
 */
public final class AdService extends NotificationListenerService
        implements AdLogic.Outside, AdRunner.Owner {
    static final String TAG = "Nonstop";
    static final String HOTSTAR = "in.startv.hotstar";

    /** Setting: whether to speed up the ads in Hotstar. */
    static final String ON = "on";

    /** Setting: whether to leave out the ads in Prime Video. */
    static final String PRIME_ON = "prime";

    /** Setting: whether the sound is off because of us. Kept on disk, so a crash can't leave it off. */
    private static final String MUTED = "muted";

    // What the app has done so far, for its screen.
    static final String PRIME_BREAKS = "primeBreaks";
    static final String HOTSTAR_BREAKS = "hotstarBreaks";
    static final String HOTSTAR_SAVED = "hotstarSaved"; // in seconds

    /** Ads that come sooner after others than this belong to the same break, in milliseconds. */
    static final long SAME_BREAK = 15_000;

    private static volatile boolean running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<AdLogic.Timer, Runnable> timers = new EnumMap<>(AdLogic.Timer.class);

    // These must not be local variables: Android only keeps weak references to some of them.
    private final SharedPreferences.OnSharedPreferenceChangeListener onSetting = (all, name) -> {
        if (ON.equals(name) || PRIME_ON.equals(name)) {
            followSettings();
        }
    };
    private final MediaSessionManager.OnActiveSessionsChangedListener onSessions = this::findPlayers;
    private final MediaController.Callback onPlayer = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            report(state);
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            reportLength(metadata);
        }

        @Override
        public void onSessionDestroyed() {
            follow(null);
        }
    };

    /** When Prime Video is installed again, Android doesn't lead it past {@link PrimeGate} anymore. */
    private final BroadcastReceiver onInstall = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            boolean isUpdate = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false);
            if (PrimeGate.PRIME.equals(intent.getData().getSchemeSpecificPart()) && !isUpdate
                    && prime != null) {
                PrimeGate.end();
                PrimeGate.start(context);
            }
        }
    };

    private SharedPreferences settings;
    private MediaSessionManager sessions;
    private AudioManager audio;
    private ExecutorService mute; // a thread for muting, which can take a TV half a second

    private AdLogic logic; // null while turned off for Hotstar
    private MediaController player; // null while Hotstar isn't open
    private AdRunner runner; // null while Hotstar isn't open, or if it can't run the ads
    private PrimePlayer prime; // null while turned off for Prime Video

    private final Note note = new Note(this, handler);
    private boolean quiet; // whether an ad plays in Hotstar
    private long quietUntil = -SAME_BREAK;

    static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("settings", MODE_PRIVATE);
    }

    /** Whether Android has started this and connected it to the players. */
    static boolean isRunning() {
        return running;
    }

    /** Android starts this by itself once you've given it access. If it hasn't, this may help. */
    static void wake(Context context) {
        if (!running) {
            requestRebind(new ComponentName(context, AdService.class));
        }
    }

    /** Adds to one of the numbers that the app's screen shows. */
    static synchronized void count(Context context, String what, int more) {
        SharedPreferences settings = settings(context);
        settings.edit().putInt(what, settings.getInt(what, 0) + more).apply();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        settings = settings(this);
        sessions = getSystemService(MediaSessionManager.class);
        audio = getSystemService(AudioManager.class);
        mute = Executors.newSingleThreadExecutor();
    }

    @Override
    public void onDestroy() {
        super.onDestroy(); // turns the sound on again
        mute.shutdown(); // once that is done
    }

    @Override
    public void onListenerConnected() {
        try {
            sessions.addOnActiveSessionsChangedListener(onSessions, me(), handler);
        } catch (SecurityException e) {
            // Android 10 can start this shortly after you've taken the access away.
            log("started without access");
            requestUnbind(); // so that it can be woken up once you give it again
            return;
        }
        running = true;
        settings.registerOnSharedPreferenceChangeListener(onSetting);
        IntentFilter installs = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        installs.addDataScheme("package");
        registerReceiver(onInstall, installs);
        followSettings();
        MainActivity.comeBack(this);
    }

    @Override
    public void onListenerDisconnected() {
        if (!running) {
            return; // Android can also stop this twice
        }
        running = false;
        settings.unregisterOnSharedPreferenceChangeListener(onSetting);
        sessions.removeOnActiveSessionsChangedListener(onSessions);
        unregisterReceiver(onInstall);
        turn(false, false);
    }

    private void followSettings() {
        turn(settings.getBoolean(ON, true), settings.getBoolean(PRIME_ON, false));
        findPlayers(sessions.getActiveSessions(me()));
    }

    private void turn(boolean hotstar, boolean primeVideo) {
        if (hotstar && logic == null) {
            log("on for Hotstar");
            logic = new AdLogic(this);
        } else if (!hotstar && logic != null) {
            log("off for Hotstar");
            follow(null);
            logic = null;
        }
        if (primeVideo && prime == null) {
            log("on for Prime Video");
            prime = new PrimePlayer(this, handler);
            PrimeGate.start(this);
        } else if (!primeVideo && prime != null) {
            log("off for Prime Video");
            prime.follow(null);
            prime = null;
            PrimeGate.end();
        }
    }

    private ComponentName me() {
        return new ComponentName(this, AdService.class);
    }

    private void findPlayers(List<MediaController> all) {
        if (logic != null) {
            MediaController found = find(all, HOTSTAR);
            if (found == null || !same(found, player)) {
                follow(found);
            }
        }
        if (prime != null) {
            prime.follow(find(all, PrimeGate.PRIME));
        }
    }

    private static MediaController find(List<MediaController> all, String app) {
        for (MediaController one : all) {
            if (app.equals(one.getPackageName())) {
                return one;
            }
        }
        return null;
    }

    static boolean same(MediaController one, MediaController other) {
        return one == null || other == null ? one == other
                : one.getSessionToken().equals(other.getSessionToken());
    }

    private void follow(MediaController newPlayer) {
        if (runner != null) {
            runner.close();
            runner = null;
        }
        if (player != null || newPlayer == null) {
            logic.stop();
        }
        if (player != null) {
            player.unregisterCallback(onPlayer);
        }
        player = newPlayer;
        if (player != null) {
            player.registerCallback(onPlayer, handler);
            reportLength(player.getMetadata());
            report(player.getPlaybackState());
            runner = new AdRunner(this, player.getSessionToken(), this);
        }
    }

    @Override
    public void onRunner(boolean ready) {
        logic.onlyMute(ready);
        if (!ready) {
            runner = null;
        }
    }

    @Override
    public void onBreakOver(long saved) {
        count(this, HOTSTAR_SAVED, (int) (saved / 1000));
    }

    private void report(PlaybackState state) {
        if (state == null) {
            return;
        }
        if (Log.isLoggable(TAG, Log.DEBUG)) { // adb shell setprop log.tag.Nonstop DEBUG
            Log.d(TAG, "state " + state.getState() + " at " + state.getPosition() + " ms of "
                    + state.getBufferedPosition() + " loaded, claims " + state.getPlaybackSpeed()
                    + ", actions " + state.getActions() + ", time "
                    + state.getLastPositionUpdateTime());
        }
        logic.onReport(new AdLogic.Report(
                state.getState() == PlaybackState.STATE_PLAYING,
                state.getState() == PlaybackState.STATE_BUFFERING,
                (state.getActions() & PlaybackState.ACTION_SEEK_TO) != 0,
                state.getPosition(),
                state.getBufferedPosition(),
                state.getPlaybackSpeed(),
                state.getLastPositionUpdateTime()));
    }

    private void reportLength(MediaMetadata metadata) {
        long length = metadata == null ? 0 : metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "length " + length + " ms");
        }
        logic.onLength(length);
    }

    @Override
    public long now() {
        return SystemClock.elapsedRealtime();
    }

    @Override
    public void setSpeed(float speed) {
        if (player != null) {
            log("ask for " + speed + "x");
            player.getTransportControls().setPlaybackSpeed(speed);
        }
    }

    @Override
    public void seekTo(long position) {
        if (player != null) {
            log("jump to " + position + " ms");
            player.getTransportControls().seekTo(position);
        }
    }

    @Override
    public void giveUp(long position) {
        if (player != null) {
            player.getTransportControls().pause();
            seekTo(position);
            Toast.makeText(this, R.string.stuck, Toast.LENGTH_LONG).show();
        }
    }

    /** Like media3 does it: with a Bluetooth speaker, it decodes everything. */
    @Override
    public boolean mayBeUndecoded() {
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (device.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                    || device.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                return false;
            }
        }
        return true;
    }

    /** Like media3 does it: four times the least that Android allows. */
    @Override
    public long queue() {
        int bytes = 4 * AudioTrack.getMinBufferSize(48_000, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        return Math.max(250, Math.min(750, bytes / (48 * 4)));
    }

    @Override
    public void setMuted(boolean muted) {
        onQuiet(muted);
        mute.execute(() -> {
            if (muted == settings.getBoolean(MUTED, false)
                    || (muted && audio.isStreamMute(AudioManager.STREAM_MUSIC))) {
                return; // in the second case you muted it yourself, so it stays muted afterwards
            }
            settings.edit().putBoolean(MUTED, muted).apply();
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    muted ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0);
            log(muted ? "sound off" : "sound on");
        });
    }

    /** The sound goes off when an ad starts in Hotstar, and on again when it's over. */
    private void onQuiet(boolean nowQuiet) {
        if (nowQuiet != quiet) {
            quiet = nowQuiet;
            note.show(quiet);
            if (quiet && now() - quietUntil > SAME_BREAK) {
                count(this, HOTSTAR_BREAKS, 1);
            }
            quietUntil = now();
        }
    }

    @Override
    public void start(AdLogic.Timer timer, long delay, Runnable action) {
        stop(timer);
        timers.put(timer, action);
        handler.postDelayed(action, delay);
    }

    @Override
    public void stop(AdLogic.Timer timer) {
        Runnable action = timers.remove(timer);
        if (action != null) {
            handler.removeCallbacks(action);
        }
    }

    @Override
    public void log(String line) {
        Log.i(TAG, line);
    }
}
