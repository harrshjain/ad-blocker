package app.fastads;

import android.content.Context;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.util.Log;

/**
 * Tells {@link PrimeLogic} what Prime Video's player does, and {@link PrimeGate} what to do about it.
 */
final class PrimePlayer extends MediaController.Callback implements PrimeLogic.Outside {
    private final Context context;
    private final Handler handler;
    private final PrimeLogic logic = new PrimeLogic(this);
    private final Runnable onTime = logic::onTime;
    private MediaController player; // null while Prime Video isn't open

    PrimePlayer(Context context, Handler handler) {
        this.context = context;
        this.handler = handler;
    }

    void follow(MediaController newPlayer) {
        if (AdService.same(player, newPlayer)) {
            return;
        }
        if (player != null) {
            player.unregisterCallback(this);
        }
        player = newPlayer;
        if (player != null) {
            player.registerCallback(this, handler);
        }
        onPlaybackStateChanged(player == null ? null : player.getPlaybackState());
    }

    @Override
    public void onPlaybackStateChanged(PlaybackState state) {
        if (state != null && Log.isLoggable(AdService.TAG, Log.DEBUG)) {
            Log.d(AdService.TAG, "Prime Video: state " + state.getState() + " at "
                    + state.getPosition() + " ms, speed " + state.getPlaybackSpeed());
        }
        logic.onState(state == null ? PrimeLogic.State.OVER : PrimeLogic.read(
                state.getState(), state.getPosition(), state.getPlaybackSpeed()));
    }

    @Override
    public void onSessionDestroyed() {
        follow(null);
    }

    @Override
    public void setAccess(Relay.Access access) {
        PrimeGate.setAccess(access);
    }

    @Override
    public void onAds() {
        PrimeGate.setTrouble(context, PrimeGate.Trouble.ADS);
    }

    @Override
    public void wakeIn(long delay) {
        dontWake();
        handler.postDelayed(onTime, delay);
    }

    @Override
    public void dontWake() {
        handler.removeCallbacks(onTime);
    }

    @Override
    public void log(String line) {
        Log.i(AdService.TAG, line);
    }
}
