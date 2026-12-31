package ru.m65.player.r53beta;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

   
                                                                                                       
                                                                                                         
   
public class PlaybackService extends Service {
    static final String CHANNEL = "m65_playback";
    static final String ACT_PREV = "ru.m65.player.r53beta.PREV", ACT_TOGGLE = "ru.m65.player.r53beta.TOGGLE",
            ACT_NEXT = "ru.m65.player.r53beta.NEXT", ACT_PLAY = "ru.m65.player.r53beta.PLAY_EXPLICIT",
            ACT_PAUSE = "ru.m65.player.r53beta.PAUSE_EXPLICIT", ACT_UPDATE = "ru.m65.player.r53beta.UPDATE";
    private PowerManager.WakeLock wakeLock;
    private MediaSession session;

    @Override
    public void onCreate() {
        super.onCreate();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "m65:playback");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
        session = new MediaSession(this, "M65");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() {
                                                                                     
                                                                                     
                                                                                    
                                                                                   
            }
            @Override public void onPause() { control(ACT_TOGGLE, -1, true); }
            @Override public void onSkipToNext() { externalSkip(ACT_NEXT); }
            @Override public void onSkipToPrevious() { externalSkip(ACT_PREV); }
            @Override public void onSeekTo(long pos) { control(ACT_UPDATE, Math.max(0,pos), false); }
            @Override public void onStop() { control(ACT_TOGGLE, -1, true); }
        });
        session.setActive(true);
    }

    private void externalSkip(String action) {
        MainActivity a = MainActivity.instance;
        if (a != null && a.playback.isActive() && !a.playback.paused) control(action, -1, false);
    }

                                                      
    private void control(String action, long seek, boolean pause) {
        MainActivity a = MainActivity.instance;
        if (a == null) return;
        if (seek >= 0) { a.playback.seekMs(seek); a.updateService(); return; }
        if (ACT_NEXT.equals(action)) a.next(true);
        else if (ACT_PREV.equals(action)) a.prev();
        else if (ACT_TOGGLE.equals(action)) {
            if (pause) a.playback.setPaused(true);
        }
    }

    private PendingIntent action(String act, int code) {
        Intent i = new Intent(this, PlaybackService.class);
        i.setAction(act);
        int flags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        return PendingIntent.getService(this, code, i, flags);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : null;
        if (ACT_PREV.equals(act) || ACT_NEXT.equals(act)) { control(act, -1, false); }
        else if (ACT_PAUSE.equals(act)) { control(ACT_TOGGLE, -1, true); }
        else if (ACT_PLAY.equals(act)) {
            MainActivity a = MainActivity.instance;
            if (a != null && a.playback.isActive() && a.playback.paused) a.playback.setPaused(false);
        }

        MainActivity a = MainActivity.instance;
        String title = "M65";
        boolean paused = true;
        long pos = 0, len = 0;
        boolean seekable = false, seeking = false;
        if (a != null) {
            Playback pb = a.playback;
            if (pb.name != null && pb.name.length() > 0) title = pb.name;
            paused = !pb.isActive() || pb.paused || pb.preparing;
            pos = pb.mediaElapsedMs();
            len = pb.mediaLengthMs();
            seekable = pb.canSeek();
            seeking = pb.seeking || pb.pendingMidiProgress() != null;
        }
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "S-Gold Media Player")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, len)
                .build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_STOP | (seekable ? PlaybackState.ACTION_SEEK_TO : 0))
                .setState(seeking ? PlaybackState.STATE_BUFFERING : paused ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_PLAYING, pos, paused || seeking ? 0f : 1f,
                        SystemClock.elapsedRealtime())
                .build());

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "Воспроизведение", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, piFlags);
        b.setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText("S-Gold Media Player")
                .setContentIntent(pi)
                .setOngoing(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_media_previous, "Назад", action(ACT_PREV, 1))
                .addAction(paused ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause,
                        paused ? "Играть" : "Пауза", action(paused ? ACT_PLAY : ACT_PAUSE, paused ? 2 : 4))
                .addAction(android.R.drawable.ic_media_next, "Вперёд", action(ACT_NEXT, 3))
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        startForeground(1, b.build());
        if (a == null || !a.playbackServiceForeground()) stopSelfResult(startId);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (session != null) { session.setActive(false); session.release(); }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
