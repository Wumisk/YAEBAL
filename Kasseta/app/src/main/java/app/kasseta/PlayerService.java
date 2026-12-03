package app.kasseta;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class PlayerService extends Service {
    static volatile String state = "{}";
    static volatile boolean running = false;

    private final List<JSONObject> queue = new ArrayList<>();
    private final List<Integer> order = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private int pos = 0;          // position inside "order"
    private boolean prepared, wantPlay, resumeAfterFocus, shuffle;
    private int repeat = 0;       // 0 off, 1 all, 2 one
    private int errors = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            publish();
            handler.postDelayed(this, 500);
        }
    };

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            pause();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes())
                .setOnAudioFocusChangeListener(change -> {
                    if (change == AudioManager.AUDIOFOCUS_GAIN) {
                        if (resumeAfterFocus) play();
                    } else {
                        boolean was = wantPlay;
                        pause();
                        resumeAfterFocus = was && change != AudioManager.AUDIOFOCUS_LOSS;
                    }
                }, handler)
                .build();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(
                new NotificationChannel("play", "Плеер", NotificationManager.IMPORTANCE_LOW));
        session = new MediaSession(this, "Kasseta");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { skip(1); }
            @Override public void onSkipToPrevious() { previous(); }
            @Override public void onSeekTo(long ms) { seek((int) ms); }
        });
        session.setActive(true);
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        handler.post(tick);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String cmd = intent == null ? null : intent.getAction();
        if (cmd == null) return START_NOT_STICKY;
        String arg = intent.getStringExtra("arg");
        try {
            switch (cmd) {
                case "play": {
                    JSONObject o = new JSONObject(arg);
                    JSONArray tracks = o.getJSONArray("tracks");
                    queue.clear();
                    for (int i = 0; i < tracks.length(); i++) queue.add(tracks.getJSONObject(i));
                    shuffle = o.optBoolean("shuffle", shuffle);
                    errors = 0;
                    reorder(o.optInt("index", 0));
                    wantPlay = true;
                    open();
                    break;
                }
                case "toggle": if (wantPlay) pause(); else play(); break;
                case "next": skip(1); break;
                case "prev": previous(); break;
                case "seek": seek(Integer.parseInt(arg)); break;
                case "shuffle":
                    if (!queue.isEmpty()) {
                        int current = order.get(pos);
                        shuffle = !shuffle;
                        reorder(current);
                    }
                    break;
                case "repeat": repeat = (repeat + 1) % 3; break;
                case "drop": drop(arg); break;
            }
        } catch (Exception e) {
            android.util.Log.e("Kasseta", "command " + cmd, e);
        }
        publish();
        return START_NOT_STICKY;
    }

    private static AudioAttributes attributes() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
    }

    private void reorder(int current) {
        order.clear();
        for (int i = 0; i < queue.size(); i++) order.add(i);
        if (shuffle) {
            Collections.shuffle(order);
            Collections.swap(order, 0, order.indexOf(current));
            pos = 0;
        } else {
            pos = current;
        }
    }

    private JSONObject track() {
        return queue.isEmpty() ? null : queue.get(order.get(pos));
    }

    private void release() {
        if (player != null) player.release();
        player = null;
        prepared = false;
    }

    private void open() {
        release();
        JSONObject t = track();
        if (t == null) return;
        MediaPlayer mp = new MediaPlayer();
        player = mp;
        try {
            mp.setAudioAttributes(attributes());
            mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            mp.setDataSource(new File(new File(getFilesDir(), "music"), t.getString("id")).getPath());
            mp.setOnPreparedListener(p -> {
                prepared = true;
                errors = 0;
                if (wantPlay) play(); else notifyState();
            });
            mp.setOnCompletionListener(p -> {
                if (repeat == 2) play();
                else if (pos + 1 < order.size() || repeat == 1) skip(1);
                else {
                    pause();
                    seek(0);
                }
            });
            mp.setOnErrorListener((p, what, extra) -> {
                failed();
                return true;
            });
            mp.prepareAsync();
            notifyState();
        } catch (Exception e) {
            failed();
        }
    }

    /** Skips a broken file; stops once every track in the queue has failed. */
    private void failed() {
        prepared = false;
        notifyState();
        if (++errors < order.size()) handler.post(() -> skip(1));
        else pause();
    }

    private void play() {
        if (queue.isEmpty()) return;
        wantPlay = true;
        resumeAfterFocus = false;
        if (prepared) {
            if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) player.start();
            else wantPlay = false;
        }
        notifyState();
    }

    private void pause() {
        wantPlay = false;
        resumeAfterFocus = false;
        if (prepared && player.isPlaying()) player.pause();
        notifyState();
    }

    private void skip(int step) {
        if (queue.isEmpty()) return;
        pos = (pos + step + order.size()) % order.size();
        wantPlay = true;
        open();
    }

    private void previous() {
        if (prepared && player.getCurrentPosition() > 3000) seek(0);
        else skip(-1);
    }

    private void seek(int ms) {
        if (prepared) player.seekTo(ms);
        notifyState();
    }

    /** Removes a deleted track from the queue. */
    private void drop(String id) {
        if (queue.isEmpty()) return;
        JSONObject current = track();
        boolean removedCurrent = current.optString("id").equals(id);
        int at = order.get(pos);
        for (int i = queue.size() - 1; i >= 0; i--) {
            if (queue.get(i).optString("id").equals(id)) {
                queue.remove(i);
                if (i < at) at--;
            }
        }
        if (queue.isEmpty()) {
            release();
            order.clear();
            state = "{}";
            stopForeground(true);
            stopSelf();
            return;
        }
        reorder(Math.min(at, queue.size() - 1));
        if (removedCurrent) {
            wantPlay = false;
            open();
        }
    }

    private void publish() {
        JSONObject t = track();
        if (t == null) return;
        try {
            state = new JSONObject()
                    .put("id", t.optString("id"))
                    .put("playing", wantPlay)
                    .put("time", prepared ? player.getCurrentPosition() : 0)
                    .put("dur", prepared ? player.getDuration() : t.optLong("dur"))
                    .put("shuffle", shuffle)
                    .put("repeat", repeat)
                    .toString();
        } catch (Exception ignored) {
        }
    }

    private PendingIntent action(String cmd) {
        return PendingIntent.getService(this, cmd.hashCode(),
                new Intent(this, PlayerService.class).setAction(cmd), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification.Action button(int icon, String label, String cmd) {
        return new Notification.Action.Builder(icon, label, action(cmd)).build();
    }

    private void notifyState() {
        JSONObject t = track();
        if (t == null) return;
        String title = t.optString("title");
        String artist = t.optString("artist");
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, prepared ? player.getDuration() : t.optLong("dur"))
                .build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                .setState(wantPlay ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        prepared ? player.getCurrentPosition() : 0, wantPlay ? 1f : 0f)
                .build());
        PendingIntent openApp = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "play")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(artist)
                .setContentIntent(openApp)
                .setOngoing(wantPlay)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(button(android.R.drawable.ic_media_previous, "Назад", "prev"))
                .addAction(button(wantPlay ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        wantPlay ? "Пауза" : "Играть", "toggle"))
                .addAction(button(android.R.drawable.ic_media_next, "Дальше", "next"))
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2))
                .build();
        try {
            startForeground(1, n);
        } catch (Exception e) {
            // Android 12+ may refuse this from the background; playback state is still valid.
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, n);
        }
        publish();
    }

    @Override
    public void onTaskRemoved(Intent root) {
        if (!wantPlay) stopSelf();
    }

    @Override
    public void onDestroy() {
        running = false;
        state = "{}";
        handler.removeCallbacksAndMessages(null);
        unregisterReceiver(noisy);
        audio.abandonAudioFocusRequest(focus);
        release();
        session.release();
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
