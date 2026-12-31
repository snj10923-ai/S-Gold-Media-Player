package ru.m65.player.r53beta;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.telephony.TelephonyManager;
import android.util.Log;

                                                                                               
final class AudioFocusController {
    private static final String TAG = "M65AudioFocus";
    private final MainActivity act;
    private final AudioManager audio;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioManager.OnAudioFocusChangeListener listener;
    private AudioFocusRequest request;
    private boolean held;
    private final Runnable monitor = new Runnable() {
        @Override public void run() {
            if (!held) return;
            if (inConversation()) interrupt("conversation");
            else handler.postDelayed(this, 250);
        }
    };

    AudioFocusController(MainActivity act) {
        this.act = act;
        audio = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
    }

                                                                         
    private boolean inConversation() {
        if (audio != null) {
            int mode = audio.getMode();
            if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) return true;
        }
        try {
            TelephonyManager phone = (TelephonyManager) act.getSystemService(Context.TELEPHONY_SERVICE);
                                                                                    
            return phone != null && phone.getCallState() == TelephonyManager.CALL_STATE_OFFHOOK;
        } catch (RuntimeException e) { return false; }
    }

    boolean acquire() {
        if (inConversation()) { release(); AppDiagnostics.i(TAG, "blocked: conversation"); return false; }
        if (held) return true;
        if (audio == null) return false;
        AudioManager.OnAudioFocusChangeListener fresh = new AudioManager.OnAudioFocusChangeListener() {
            @Override public void onAudioFocusChange(final int change) {
                                                                                                 
                final AudioManager.OnAudioFocusChangeListener source = this;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (listener != source || !held) return;
                        AppDiagnostics.i(TAG, "focus change=" + change);
                        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                            interrupt("focus loss");
                        else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
                            act.playback.setDucked(true);
                        else if (change == AudioManager.AUDIOFOCUS_GAIN)
                            act.playback.setDucked(false);                           
                    }
                });
            }
        };
        listener = fresh;
        try {
            int result;
            if (Build.VERSION.SDK_INT >= 26) {
                request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                        .setAcceptsDelayedFocusGain(false).setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(fresh, handler).build();
                result = audio.requestAudioFocus(request);
            } else {
                result = audio.requestAudioFocus(fresh, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
            held = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            AppDiagnostics.i(TAG, "request result=" + result);
            if (held) handler.post(monitor); else release();
            return held;
        } catch (RuntimeException e) { Log.w(TAG, "request failed", e); release(); return false; }
    }

    boolean hasFocus() { return held; }

    private void interrupt(String reason) {
        AppDiagnostics.i(TAG, "pause: " + reason);
        act.playback.setPaused(true);
        release();                                                       
        act.updateService();
        if (act.view != null) act.view.invalidate();
    }

    void release() {
        held = false;
        handler.removeCallbacks(monitor);
        AudioManager.OnAudioFocusChangeListener old = listener;
        AudioFocusRequest oldRequest = request;
        listener = null; request = null;
        if (act.playback != null) act.playback.setDucked(false);
        if (audio == null || old == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && oldRequest != null) audio.abandonAudioFocusRequest(oldRequest);
            else audio.abandonAudioFocus(old);
        } catch (RuntimeException e) { Log.w(TAG, "abandon failed", e); }
    }
}
