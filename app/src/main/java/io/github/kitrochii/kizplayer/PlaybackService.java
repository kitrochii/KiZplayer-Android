package io.github.kitrochii.kizplayer;

import android.app.PendingIntent;
import android.content.*;
import android.os.*;
import androidx.media3.common.*;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.audio.*;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.session.*;
import org.json.*;
import java.util.ArrayList;

public final class PlaybackService extends MediaSessionService implements Player.Listener {
    static final String DEMO = "asset:///first-light.wav";
    private MediaSession session;
    private ExoPlayer player;
    private SharedPreferences prefs;
    private int failedMatches;
    private final Runnable skipMissing = () -> {
        if (player.getPlayerError() == null || !player.getPlayWhenReady() || !player.hasNextMediaItem()
                || player.getRepeatMode() == Player.REPEAT_MODE_ONE) return;
        failedMatches++;
        player.seekToNextMediaItem();
        player.prepare();
    };
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final Runnable checkpoint = new Runnable() {
        public void run() {
            savePosition();
            if (player.isPlaying()) timer.postDelayed(this, 5000);
        }
    };

    static MediaItem track(String uri, String title, String artist) {
        Catalog.remember(new Catalog.Song(uri,artist,title,0));
        return new MediaItem.Builder().setMediaId(uri).setUri(uri)
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).setArtist(artist).build()).build();
    }

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    @Override public void onCreate() {
        super.onCreate();
        Extractor.attach(this);
        prefs = getSharedPreferences("player", MODE_PRIVATE);
        int[] gains = new int[5];
        for (int i = 0; i < gains.length; i++) gains[i] = prefs.getInt("eq"+i, 0);
        Signal.gains = gains;
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this) {
            @Override protected AudioSink buildAudioSink(Context context, boolean floats, boolean params) {
                return new DefaultAudioSink.Builder(context)
                        .setAudioProcessors(new AudioProcessor[]{new Signal()}).build();
            }
        };
        ResolvingDataSource.Factory streams = new ResolvingDataSource.Factory(new DefaultDataSource.Factory(this),
                spec -> "kiz".equals(spec.uri.getScheme())
                        ? spec.withUri(android.net.Uri.parse(Catalog.resolve(spec.uri.toString()))) : spec);
        player = new ExoPlayer.Builder(this, renderers).setMediaSourceFactory(new DefaultMediaSourceFactory(streams))
                .setAudioAttributes(AudioAttributes.DEFAULT, true)
                .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_LOCAL).build();
        restore();
        player.addListener(this);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        session = new MediaSession.Builder(this, player).setSessionActivity(open).build();
    }

    private void restore() {
        ArrayList<MediaItem> list = new ArrayList<>();
        try {
            JSONArray data = new JSONArray(prefs.getString("queue", "[]"));
            for (int i = 0; i < data.length(); i++) {
                JSONArray row = data.getJSONArray(i);
                list.add(track(row.getString(0), row.getString(1), row.getString(2)));
            }
        } catch (JSONException ignored) { list.clear(); }
        if (list.isEmpty()) list.add(track(DEMO, "First Light", "KiZplayer"));
        player.setMediaItems(list, Math.min(list.size()-1, prefs.getInt("index", 0)), prefs.getLong("pos", 0));
        player.setRepeatMode(prefs.getInt("repeat", 0));
        player.setShuffleModeEnabled(prefs.getBoolean("shuffle", false));
        if (!player.getCurrentMediaItem().mediaId.startsWith("kiz:")) player.prepare();
    }

    private void savePosition() {
        prefs.edit().putInt("index", Math.max(0, player.getCurrentMediaItemIndex()))
                .putLong("pos", player.getPlaybackState() == Player.STATE_ENDED ? 0 : player.getCurrentPosition())
                .putInt("repeat", player.getRepeatMode()).putBoolean("shuffle", player.getShuffleModeEnabled()).apply();
    }

    @Override public void onPlayerError(PlaybackException error) {
        MediaItem current = player.getCurrentMediaItem();
        if (current != null && current.mediaId.startsWith("kiz://match/") && failedMatches < 2
                && player.getPlayWhenReady() && player.hasNextMediaItem()
                && player.getRepeatMode() != Player.REPEAT_MODE_ONE)
            timer.postDelayed(skipMissing, 30000);
    }

    @Override public void onPlayWhenReadyChanged(boolean play, int reason) {
        if (!play) timer.removeCallbacks(skipMissing);
    }

    @Override public void onMediaItemTransition(MediaItem item, int reason) {
        timer.removeCallbacks(skipMissing);
    }

    @Override public void onPlaybackStateChanged(int state) {
        if (state == Player.STATE_READY) failedMatches = 0;
        if (state != Player.STATE_IDLE) timer.removeCallbacks(skipMissing);
    }

    @Override public void onEvents(Player p, Player.Events events) {
        if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
            JSONArray data = new JSONArray();
            for (int i = 0; i < p.getMediaItemCount(); i++) {
                MediaItem item = p.getMediaItemAt(i);
                data.put(new JSONArray().put(item.mediaId).put(String.valueOf(item.mediaMetadata.title))
                        .put(String.valueOf(item.mediaMetadata.artist)));
            }
            prefs.edit().putString("queue", data.toString()).apply();
        }
        timer.removeCallbacks(checkpoint);
        checkpoint.run();
    }

    @Override public MediaSession onGetSession(MediaSession.ControllerInfo info) { return session; }

    @Override public void onDestroy() {
        timer.removeCallbacks(skipMissing);
        timer.removeCallbacks(checkpoint);
        savePosition();
        player.removeListener(this);
        session.release();
        player.release();
        super.onDestroy();
    }
}
