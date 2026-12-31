package ru.m65.player.r53beta;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.Settings;
import android.view.Window;
import android.view.WindowManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

                                                                                                                  
public class MainActivity extends Activity {
    static {
                                                                                     
        try { System.loadLibrary("c++_shared"); } catch (Throwable e) { }
        System.loadLibrary("m65");
    }

    static native boolean nInit(byte[] prog, byte[] data, byte[] pieces);
    static native int nLoad(byte[] file);                             
    static native int nLoadPlayback(byte[] file, boolean hybrid);
    static native long nJitHits();
    static native boolean nHybridActive();
    static native void nSeekEpoch(long epoch);
    static native long nSeekSamples(long sample, long epoch);
    static native void nClosePlayback();
    static native long nSeekCacheBytes();
    static native int nSeekCacheCount();
    static native int nRender(short[] out);
    static native int nRate();
    static native int nDurationMs();
    static native boolean nMp3Begin(int rate);
    static native byte[] nMp3Encode(short[] pcm, int n);
    static native byte[] nMp3End();
    static native void nMp3Abort();

    private String installedVersionName = "не определена";
    String installedVersionName() { return installedVersionName; }
    static native void nSetHeadsetVolume(int level);
    static native int nHeadsetGain();
    static native void nHeadsetOutput(short[] samples, int count);
    static final Object LOCK = new Object();
    private static boolean sInitDone = false;

    PhoneView view;
    private android.widget.FrameLayout contentRoot;
    private android.widget.EditText searchEditor;
    Playback playback;
    Converter converter;
    SharedPreferences prefs;

                                 
    final List<String> playlist = new ArrayList<String>();
    int current = -1;
    int background = BackgroundCatalog.NATURE;
    int headsetVolume = 4;
    boolean folderShuffle, folderSequential;

    int panelPlayMode() {
        return folderMode ? (!folderLoop ? 0 : folderShuffle ? 2 : folderSequential ? 3 : 1)
                : (repeatTrack ? 0 : shuffle ? 2 : repeatList ? 1 : 3);
    }
    void cyclePanelPlayMode() {
        int m=(panelPlayMode()+1)%4;
        if(folderMode){folderLoop=m!=0;folderShuffle=m==2;folderSequential=m==3;}
        else {repeatTrack=m==0;repeatList=m==1||m==2;shuffle=m==2;}
        saveState();
    }
    volatile int audioBufferMs = Playback.AUDIO_BUFFER_MS;
    final boolean hybridJit = true;                                                                 
    static final int ENGINE_TEAKLITE = 0, ENGINE_PLAYER_MA2 = 1;
    volatile int midiEngineChoice = MidiEngineChoice.DSP;
    boolean usesYamahaMidi() { return MidiEngineChoice.usesYamaha(midiEngineChoice); }
    volatile boolean mmfMa7;                                  
    boolean smafVibration, smafBacklight, smafFlashlight;
    private TorchEffects torchEffects;
    private final android.os.Handler effectHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean effectsForeground, effectVib;
    private float effectBrightness = -1f;
    private float oldBrightness;
    private long vibRefresh;
    private final Runnable effectPoll = new Runnable() {
        @Override public void run() {
            if (!effectsForeground) return;
            updateSmafEffects();
            effectHandler.postDelayed(this, (smafVibration || smafBacklight || smafFlashlight) && playback != null && playback.active ? 8 : 80);
        }
    };
    private void updateSmafEffects() {
        int mask = effectsForeground && playback != null && (smafVibration || smafBacklight || smafFlashlight) ? playback.smafEffectState() : 0;
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            if (smafFlashlight && effectsForeground && torchEffects == null) torchEffects = new TorchEffects(this);
            if (torchEffects != null) torchEffects.update(smafFlashlight && effectsForeground, (mask & SmafEffects.LED) != 0);
        }
        boolean vib = smafVibration && (mask & SmafEffects.VIB) != 0;
        float lightLevel = SmafEffects.backlightLevel(smafBacklight, mask);
        long now = android.os.SystemClock.uptimeMillis();
        if (vib != effectVib || (vib && now >= vibRefresh)) {
            effectVib = vib; vibRefresh = now + 200;
            try {
                android.os.Vibrator motor = (android.os.Vibrator)getSystemService(VIBRATOR_SERVICE);
                if (motor != null && motor.hasVibrator()) {
                    if (vib) motor.vibrate(300); else motor.cancel();
                }
            } catch (RuntimeException e) { AppDiagnostics.i("SGMP-Yamaha", "Vibration unavailable: " + e); }
        }
        if (lightLevel != effectBrightness) {
            android.view.WindowManager.LayoutParams a = getWindow().getAttributes();
            if (lightLevel >= 0f) {
                if (effectBrightness < 0f) oldBrightness = a.screenBrightness;
                a.screenBrightness = lightLevel;
            } else a.screenBrightness = oldBrightness;
            getWindow().setAttributes(a); effectBrightness = lightLevel;
        }
    }
    void toggleSmafVibration() {
        smafVibration = !smafVibration; prefs.edit().putBoolean("smafVibration", smafVibration).apply(); updateSmafEffects();
    }
    void toggleSmafFlashlight() {
        smafFlashlight = !smafFlashlight; prefs.edit().putBoolean("smafFlashlight", smafFlashlight).apply(); updateSmafEffects();
    }
    void toggleSmafBacklight() {
        smafBacklight = !smafBacklight; prefs.edit().putBoolean("smafBacklight", smafBacklight).apply(); updateSmafEffects();
    }
    @Override protected void onPause() {
        effectsForeground = false; effectHandler.removeCallbacks(effectPoll); updateSmafEffects(); super.onPause();
    }
    String bgPath = null;                              
    boolean repeatTrack = false;
    boolean repeatList = true;                                                        
    boolean shuffle = false;
    String lastDir = null;

                                                                                                           
                                                            
    final List<String> folder = new ArrayList<String>();
    int folderCur = -1;
    boolean folderMode = false;
    String folderDir = null;

                                                                                    
    AudioFocusController audioFocus;
    boolean takeAudioFocus() { return audioFocus.acquire(); }
    void releaseAudioFocus() { if (audioFocus != null) audioFocus.release(); }

                                                                                                
    boolean repeatOne() { return folderMode ? !folderLoop : repeatTrack; }

    boolean folderLoop = false;                                                                                        

    List<String> queue() { return folderMode ? folder : playlist; }
    int queuePos() { return folderMode ? folderCur : current; }

                                                                     
    String currentName() {
        List<String> q = queue(); int i = queuePos();
        return i >= 0 && i < q.size() ? displayName(q.get(i)) : null;
    }

    void playFolder(String dir, List<String> files, int idx) {
        if (idx < 0 || idx >= files.size()) return;
        if (converter != null && converter.running) return;
        folder.clear(); folder.addAll(files);
        folderDir = dir; folderMode = true;
        playFolderIndex(idx);
    }

    private void playFolderIndex(int idx) {
        if (idx < 0 || idx >= folder.size()) return;
        if (converter != null && converter.running) return;
        folderCur = idx;
        playback.start(folder.get(idx));
        if (view != null) view.onTrackChanged();
        updateService();
    }

                                                                                                           
    void stopFolder() {
        if (!folderMode) return;
        folderMode = false;
        playback.stopFolderAsync();
        updateService();
    }

                                                                                            
    boolean deleteFolderFile(String path) {
        if (!folderMode || path == null || folderDir == null) return false;
        int removed = folder.indexOf(path);
        if (removed < 0 || (converter != null && converter.running)) return false;
        File f = new File(path);
        try {
            if (!f.isFile() || !hasStorageAccess()
                    || StorageRoots.containingRoot(storageRoots(), f) == null
                    || !new File(folderDir).getCanonicalFile().equals(f.getParentFile().getCanonicalFile())
                    || !f.getCanonicalFile().getParentFile().equals(f.getParentFile().getCanonicalFile())
                    || !f.delete()) return false;
        } catch (IOException | SecurityException e) {
            return false;
        }
                                                                                         
        removeTracks(java.util.Collections.singleton(path));
        folder.remove(removed);
                                                                                 
        if (folderCur != removed && folderCur >= 0) {
            if (folderCur > removed) folderCur--;
            updateService();
            return true;
        }
                                                                                  
        for (int step = 0; step < folder.size(); step++) {
            int idx = (removed + step) % folder.size();
            if (new File(folder.get(idx)).isFile()) {
                playFolderIndex(idx);
                return true;
            }
        }
        playback.stop();
        folderMode = false;
        folder.clear();
        folderCur = -1;
        folderDir = null;
        updateService();
        return true;
    }

                                                                        
    String addFolderTrack() {
        if (!folderMode || folderCur < 0 || folderCur >= folder.size()) return null;
        String s = folder.get(folderCur);
        addToPlaylist(s);
        return s;
    }

                                                                                            
    void restartSelectedFromFooter() {
        if(playback==null || !playback.footerShowsPlay())return;
        int selected=queuePos();
        if(SettingsSelectorHit.selectedTrack(selected,queue().size()))playQueued(selected);
    }

                                                                          
    void playCurrent() {
        if (folderMode) playFolderIndex(Math.max(0, folderCur));
        else if (!playlist.isEmpty()) playIndex(Math.max(0, current));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            String name=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
            if(name!=null&&!name.isEmpty())installedVersionName=name;
        } catch(PackageManager.NameNotFoundException ignored) {}
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setBackgroundColor(Color.BLACK);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        WineRemoteClient.install(this);
        instance = this;
        prefs = getSharedPreferences("m65", MODE_PRIVATE);
        loadState();
        nSetHeadsetVolume(headsetVolume);
        playback = new Playback(this);
        playback.setHeadsetGain(nHeadsetGain());
        audioFocus = new AudioFocusController(this);
        converter = new Converter(this);
        view = new PhoneView(this);
                                                                                 
        contentRoot = new android.widget.FrameLayout(this);
        contentRoot.addView(view, new android.widget.FrameLayout.LayoutParams(-1, -1));
        searchEditor = new android.widget.EditText(this) {
            @Override public boolean onKeyPreIme(int keyCode, android.view.KeyEvent event) {
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                        && event.getAction() == android.view.KeyEvent.ACTION_UP) {
                    closeInlineSearch();
                    return true;
                }
                return super.onKeyPreIme(keyCode, event);
            }
        };
        searchEditor.setSingleLine(true);
        searchEditor.setTextColor(Color.WHITE);
        searchEditor.setHintTextColor(0x99ffffff);
        searchEditor.setHint("Поиск");
        searchEditor.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchEditor.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        searchEditor.setBackgroundColor(Color.TRANSPARENT);
        searchEditor.setPadding(0,0,0,0);
        searchEditor.setVisibility(android.view.View.GONE);
        searchEditor.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence t,int a,int c,int n) {}
            public void onTextChanged(CharSequence t,int start,int before,int count) {
                if (view != null) view.searchChanged(t.toString());
            }
            public void afterTextChanged(android.text.Editable e) {}
        });
        searchEditor.setOnEditorActionListener((v, actionId, event) -> {
            closeInlineSearch();
            return true;
        });
        contentRoot.addView(searchEditor, new android.widget.FrameLayout.LayoutParams(1,1));
        setContentView(contentRoot);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        playback.warmYamaha();
        handleIntent(getIntent());

    }

    void openInlineSearch() {
        if (searchEditor == null || view == null) return;
        view.searchOpened();
        searchEditor.setText("");
        searchEditor.setVisibility(android.view.View.VISIBLE);
        positionSearchEditor();
        searchEditor.requestFocus();
        searchEditor.post(() -> {
            android.view.inputmethod.InputMethodManager ime =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (ime != null && searchEditor.getVisibility() == android.view.View.VISIBLE)
                ime.showSoftInput(searchEditor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
    }

    void closeInlineSearch() {
        if (searchEditor == null || searchEditor.getVisibility() != android.view.View.VISIBLE) return;
        android.view.inputmethod.InputMethodManager ime =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (ime != null) ime.hideSoftInputFromWindow(searchEditor.getWindowToken(), 0);
        searchEditor.setVisibility(android.view.View.GONE);
        searchEditor.clearFocus();
        if (view != null) { view.searchClosed(); view.requestFocus(); }
    }

    void positionSearchEditor() {
        if (searchEditor == null || view == null || searchEditor.getVisibility() != android.view.View.VISIBLE) return;
        float factor = view.scale;
        if (factor <= 0) return;
        float x = view.searchTitleStart();
        int left = Math.max(0, (int)(view.ox + x*factor));
        int top = Math.max(0, (int)(view.oy + factor*.9f));
        int w = Math.max(20, (int)((112-x)*factor));
        int h = Math.max(14, (int)(15*factor));
        android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams) searchEditor.getLayoutParams();
        if (lp.leftMargin != left || lp.topMargin != top || lp.width != w || lp.height != h) {
            lp.leftMargin=left; lp.topMargin=top; lp.width=w; lp.height=h;
            searchEditor.setLayoutParams(lp);
        }
        searchEditor.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 9.5f*factor);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent i) {
        if (i != null && Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) {
            Uri uri = i.getData();
            String s = uri.toString();
            if ("file".equals(uri.getScheme()) && TrackScanner.format(displayName(s)) == TrackScanner.UNKNOWN) {
                android.widget.Toast.makeText(this, "Формат не поддерживается",
                        android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
                                                                              
                                                                                 
            int idx = playlist.indexOf(s);
            if (idx < 0) { playlist.add(s); idx = playlist.size() - 1; saveState(); }
            playIndex(idx);
        }
    }

    @Override
    protected void onDestroy() {
        effectsForeground = false; effectHandler.removeCallbacks(effectPoll); updateSmafEffects();
        if (torchEffects != null) { torchEffects.close(); torchEffects = null; }
        if (view != null) { view.cancelFileScan(); view.shutdownBrowserLoader(); }
        if (converter != null && converter.running) converter.cancel = true;
        playback.stop();
        playback.closeYamaha();
        updateService();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (view != null && view.onBack()) return;
        super.onBackPressed();
    }

                      
    void loadState() {
        playlist.clear();
        String pl = prefs.getString("playlist", "");
        for (String s : pl.split("\n")) if (s.trim().length() > 0 && displayName(s).trim().length() > 0) playlist.add(s);
        current = prefs.getInt("current", playlist.isEmpty() ? -1 : 0);
        if (current >= playlist.size()) current = playlist.isEmpty() ? -1 : 0;
        background = prefs.getInt("bg", BackgroundCatalog.NATURE);
        smafVibration = prefs.getBoolean("smafVibration", false);
        smafBacklight = prefs.getBoolean("smafBacklight", false);
        smafFlashlight = prefs.getBoolean("smafFlashlight", false);
        headsetVolume = Math.max(1, Math.min(4, prefs.getInt("headsetVolume", 4)));
        audioBufferMs = Playback.normalizeBufferMs(prefs.getInt("audioBufferMs", Playback.AUDIO_BUFFER_MS));
        mmfMa7 = prefs.getBoolean("mmfMa7Experimental", true);
        final String midiKey="midiEngineIndependentR57";
        if(prefs.contains(midiKey)) {
            midiEngineChoice=MidiEngineChoice.checked(prefs.getInt(midiKey,MidiEngineChoice.DSP));
        } else {
            midiEngineChoice=MidiEngineChoice.migrate(prefs.getInt("midiEngineR54v12",ENGINE_TEAKLITE)==ENGINE_PLAYER_MA2,prefs.getBoolean("mmfMa7Experimental",false));
            prefs.edit().putInt(midiKey,midiEngineChoice).apply();
        }
        bgPath = prefs.getString("bgPath", null);
        if (background == BackgroundCatalog.CUSTOM && bgPath == null) background = 0;                                       
        repeatTrack = prefs.getBoolean("repeatTrack", false);
        repeatList = prefs.getBoolean("repeatList", true);
        shuffle = prefs.getBoolean("shuffle", false);
        lastDir = prefs.getString("lastDir", null);
        folderLoop = prefs.getBoolean("folderLoop", false);
        folderShuffle = prefs.getBoolean("folderShuffle176",false);
        folderSequential = prefs.getBoolean("folderSequential176",false);
    }

    void setHeadsetVolume(int level) {
        headsetVolume = Math.max(1, Math.min(4, level));
        nSetHeadsetVolume(headsetVolume);
        if (playback != null) playback.setHeadsetGain(nHeadsetGain());
        prefs.edit().putInt("headsetVolume", headsetVolume).apply();
    }

    int setAudioBufferMs(int ms) {
        audioBufferMs = Playback.normalizeBufferMs(ms);
        prefs.edit().putInt("audioBufferMs", audioBufferMs).apply();
        return playback != null ? playback.applyAudioBufferMs() : 0;
    }

    void changeMidiEngine(int direction) {
        midiEngineChoice=MidiEngineChoice.move(midiEngineChoice,direction);
        prefs.edit().putInt("midiEngineIndependentR57",midiEngineChoice)
                .putInt("midiEngineR54v12",usesYamahaMidi()?ENGINE_PLAYER_MA2:ENGINE_TEAKLITE).apply();
        if(midiEngineChoice==MidiEngineChoice.MA7 && playback!=null)playback.warmMa7();
    }

    void setMmfMa7(boolean enabled) {
        mmfMa7 = enabled;
        prefs.edit().putBoolean("mmfMa7Experimental", enabled).apply();
        if (enabled && playback != null) playback.warmMa7();
    }

    void saveState() {
        StringBuilder sb = new StringBuilder();
        for (String s : playlist) sb.append(s).append('\n');
        prefs.edit().putString("playlist", sb.toString()).putInt("current", current).putInt("bg", background).putString("bgPath", bgPath)
                .putBoolean("repeatTrack", repeatTrack).putBoolean("repeatList", repeatList)
                .putBoolean("shuffle", shuffle).putString("lastDir", lastDir).putBoolean("folderLoop", folderLoop).putBoolean("folderShuffle176",folderShuffle).putBoolean("folderSequential176",folderSequential).apply();
    }

                                 
    void playIndex(int idx) {
        if (idx < 0 || idx >= playlist.size()) return;
        if (converter != null && converter.running) return;                                
        current = idx;
        folderMode = false;                                                                    
        saveState();
        playback.start(playlist.get(idx));
        if (view != null) view.onTrackChanged();
        updateService();
    }

    private void playQueued(int n) { if (folderMode) playFolderIndex(n); else playIndex(n); }

    void next(boolean userAction) {
        List<String> q = queue(); int cur = queuePos();
        if (q.isEmpty()) return;
        int n;
        if ((folderMode ? folderLoop && folderShuffle : shuffle && !repeatTrack) && q.size() > 1) {
            do { n = (int) (Math.random() * q.size()); } while (n == cur);
        } else {
            n = cur + 1;
            if (n >= q.size()) {
                if (!userAction && (folderMode ? folderSequential : !repeatList)) return;                           
                n = 0;
            }
        }
        playQueued(n);
    }

    void prev() {
        List<String> q = queue();
        if (q.isEmpty()) return;
        int n = queuePos() - 1;
        if (n < 0) n = q.size() - 1;
        playQueued(n);
    }

                                                                                          
    void trackFinished() {
        next(false);
    }

    void removeTrack(int idx) {
        if (idx < 0 || idx >= playlist.size()) return;
        boolean wasCurrent = idx == current;
        playlist.remove(idx);
        if (idx < current) current--;
        if (playlist.isEmpty()) current = -1;
        else if (current >= playlist.size()) current = playlist.size() - 1;
        if (wasCurrent && !folderMode) playback.stop();
        saveState();
    }

                                                                                                            
    void removeTracks(java.util.Set<String> rm) {
        if (rm.isEmpty()) return;
        int n = playlist.size();
        String cur = current >= 0 && current < n ? playlist.get(current) : null;
        boolean curGone = !folderMode && cur != null && rm.contains(cur);                                     
        String next = null;
        if (curGone) {
            for (int k = 1; k < n; k++) {
                String s = playlist.get((current + k) % n);
                if (!rm.contains(s)) { next = s; break; }
            }
        }
        List<String> keep = new ArrayList<String>();
        for (String s : playlist) if (!rm.contains(s)) keep.add(s);
        playlist.clear();
        playlist.addAll(keep);
        String target = curGone ? next : cur;
        current = -1;
        for (int i = 0; i < playlist.size() && target != null; i++) if (playlist.get(i) == target) { current = i; break; }
        if (current < 0 && !playlist.isEmpty()) current = 0;
        if (curGone) {
            boolean wasPlaying = playback.isActive() && !playback.paused;
            playback.stop();
            saveState();
            if (wasPlaying && next != null) playIndex(current);
        }
        saveState();
        updateService();
    }

                                                                                                       
    void clearPlaylist() {
        playlist.clear();
        current = -1;
        if (!folderMode) playback.stop();
        saveState();
        updateService();
    }

                                                                 
    void moveTrack(int from, int to) {
        if (from < 0 || from >= playlist.size() || to < 0 || to >= playlist.size() || from == to) return;
        String it = playlist.remove(from);
        playlist.add(to, it);
        if (current == from) current = to;
        else if (from < current && to >= current) current--;
        else if (from > current && to <= current) current++;
        saveState();
    }

    void addToPlaylist(String path) {
        addToPlaylistBatch(java.util.Collections.singletonList(path));
    }

                                                                             
    void addToPlaylistBatch(List<String> paths) {
        java.util.Set<String> existing = new java.util.HashSet<String>();
        for (String path : playlist) existing.add(canonicalPlaylistPath(path));
        boolean changed = false;
        for (String path : paths) {
            if (path == null || displayName(path).trim().length() == 0) continue;
            if (!existing.add(canonicalPlaylistPath(path))) continue;
            playlist.add(path);
            if (current < 0) current = playlist.size() - 1;
            changed = true;
        }
        if (changed) saveState();
    }

    private static String canonicalPlaylistPath(String path) {
        try { return new File(path).getCanonicalPath(); }
        catch (IOException | SecurityException e) { return new File(path).getAbsolutePath(); }
    }

                                                                           
                                                                                   
    int[] deleteSelectedDiskPaths(List<String> paths) {
        int[] counts = {0, 0};
        if (!hasStorageAccess() || (converter != null && converter.running)) {
            counts[1] = paths.size(); return counts;
        }
        List<File> roots = storageRoots();
        java.util.Set<String> deleted = new java.util.HashSet<String>();
        if (folderMode) stopFolder();
        for (String path : paths) {
            try {
                File f = new File(path).getAbsoluteFile();
                File root = StorageRoots.containingRoot(roots, f);
                if (root == null || f.getCanonicalFile().equals(root.getCanonicalFile())
                        || !f.exists() || java.nio.file.Files.isSymbolicLink(f.toPath())) {
                    counts[1]++; continue;
                }
                boolean[] error = {false};
                int before = deleted.size();
                deleteSupportedTree(f, root, deleted, error);
                if (error[0]) counts[1]++;
                if (deleted.size() > before || !f.exists()) counts[0]++;
            } catch (IOException | SecurityException e) { counts[1]++; }
        }
        if (!deleted.isEmpty()) {
            java.util.Set<String> refs = new java.util.HashSet<String>();
            for (String path : playlist)
                if (deleted.contains(canonicalPlaylistPath(path))) refs.add(path);
            if (!refs.isEmpty()) removeTracks(refs);
            saveState();
        }
        return counts;
    }

                                                                                        
    private void deleteSupportedTree(File f, File root, java.util.Set<String> deleted,
                                     boolean[] error) throws IOException {
        if (!StorageRoots.contains(root, f) || f.getCanonicalFile().equals(root.getCanonicalFile())
                || f.getParentFile() == null
                || !f.getCanonicalFile().getParentFile().equals(f.getParentFile().getCanonicalFile())
                || java.nio.file.Files.isSymbolicLink(f.toPath())) {
            error[0] = true; return;
        }
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children == null) { error[0] = true; return; }
            for (File child : children) {
                try { deleteSupportedTree(child, root, deleted, error); }
                catch (IOException | SecurityException ex) { error[0] = true; }
            }
                                                                            
            File[] remaining = f.listFiles();
            if (remaining == null) { error[0] = true; return; }
            if (remaining.length == 0 && !f.delete()) error[0] = true;
            return;
        }
        if (!f.isFile() || TrackScanner.format(f.getName()) == TrackScanner.UNKNOWN) return;
        String canon = f.getCanonicalPath();
        if (f.delete()) deleted.add(canon);
        else error[0] = true;
    }

                                                                                                                 
    static MainActivity instance;
    private boolean serviceOn = false;
    private boolean serviceStarting = false;
    private int serviceState = -1;

    void updateService() {
        if(view!=null)view.refreshFooter();
        boolean want = playback.active;
        int st = playback.stateVersion * 31 + (playback.preparing ? 1 : 0);
        try {
            if (want && (!serviceOn || (!serviceStarting && st != serviceState))) {
                Intent i = new Intent(this, PlaybackService.class);
                i.setAction(PlaybackService.ACT_UPDATE);
                boolean starting = !serviceOn && Build.VERSION.SDK_INT >= 26;
                if (starting) startForegroundService(i); else startService(i);
                serviceStarting = starting;
                serviceOn = true;
                serviceState = st;
            } else if (!want && serviceOn && !serviceStarting) {
                stopService(new Intent(this, PlaybackService.class));
                serviceOn = false;
                serviceState = -1;
            }
        } catch (Throwable e) { }
    }

                                                                                      
    boolean playbackServiceForeground() {
        serviceStarting = false;
                                                                         
                                                                              
        if (!playback.active) {
            serviceOn = false;
            serviceState = -1;
            return false;
        }
        updateService();
        return true;
    }

                      
    static final class TrackProperties {
        final String name;
        final long size;
        final java.util.Map<String,String> tags;
        final String embeddedText;
        TrackProperties(String name, long size, java.util.Map<String,String> tags, String embeddedText) {
            this.name = name; this.size = size; this.tags = tags; this.embeddedText = embeddedText;
        }
    }

    TrackProperties readTrackProperties(String s) {
        String name = displayName(s);
        long size = -1;
        Uri uri = s.startsWith("content:") || s.startsWith("file:") ? Uri.parse(s) : null;
        if (uri != null && "content".equals(uri.getScheme())) {
            String nameColumn = android.provider.OpenableColumns.DISPLAY_NAME;
            String sizeColumn = android.provider.OpenableColumns.SIZE;
            try (android.database.Cursor c = getContentResolver().query(uri,
                    new String[]{nameColumn, sizeColumn}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int ni = c.getColumnIndex(nameColumn), si = c.getColumnIndex(sizeColumn);
                    if (ni >= 0 && !c.isNull(ni) && !c.getString(ni).trim().isEmpty()) name = c.getString(ni);
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                }
            } catch (RuntimeException ignored) { }
            if (size < 0) try (android.content.res.AssetFileDescriptor d = getContentResolver().openAssetFileDescriptor(uri, "r")) {
                if (d != null) size = d.getLength();
            } catch (IOException | RuntimeException ignored) { }
        } else {
            try {
                String local = uri == null ? s : uri.getPath();
                if (local != null) {
                    File f = new File(local);
                    if (f.isFile()) { name = f.getName(); size = f.length(); }
                }
            } catch (RuntimeException ignored) { }
        }
        TrackMetadata.Details details = new TrackMetadata.Details(java.util.Collections.emptyMap(), "");
        try (InputStream in = uri == null ? new FileInputStream(new File(s))
                : getContentResolver().openInputStream(uri)) {
            details = TrackMetadata.readDetails(in);
        } catch (IOException | RuntimeException ignored) { }
        return new TrackProperties(name, size, details.tags, details.embeddedText);
    }

    byte[] readTrack(String s) throws IOException {
        InputStream in;
        if (s.startsWith("content:") || s.startsWith("file:")) in = getContentResolver().openInputStream(Uri.parse(s));
        else in = new FileInputStream(new File(s));
        return readAll(in);
    }

    static String displayName(String s) {
        String n = s;
        try { n = Uri.decode(n); } catch (Throwable e) { }
        int k = n.lastIndexOf('/');
        if (k >= 0) n = n.substring(k + 1);
        k = n.lastIndexOf(':');                                                   
        if (k >= 0) n = n.substring(k + 1);
        return n;
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toByteArray();
    }

    void ensureInit() throws IOException {
        synchronized (LOCK) {
            if (sInitDone) return;
            byte[] prog = readAll(getAssets().open("prog.bin"));
            byte[] data = readAll(getAssets().open("data.bin"));
            byte[] pieces = readAll(getAssets().open("pieces.bin"));
            if (!nInit(prog, data, pieces)) throw new IOException("init failed");
            sInitDone = true;
        }
    }

                                                    
    boolean hasStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try { if (Environment.isExternalStorageManager()) return true; } catch (Throwable e) { }
        }
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            return false;
        try { return Environment.getExternalStorageDirectory().list() != null; }
        catch (SecurityException e) { return false; }
    }

                                                                                   
    List<File> storageRoots() {
        List<File> roots = new ArrayList<File>();
        StorageRoots.addUnique(roots, Environment.getExternalStorageDirectory());
                                                                                   
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                StorageManager sm = (StorageManager) getSystemService(STORAGE_SERVICE);
                if (sm != null) for (StorageVolume volume : sm.getStorageVolumes()) {
                    if (!volume.isRemovable()) continue;
                    String state = volume.getState();
                    if (Environment.MEDIA_MOUNTED.equals(state) || Environment.MEDIA_MOUNTED_READ_ONLY.equals(state))
                        StorageRoots.addUnique(roots, volume.getDirectory());
                }
            } catch (RuntimeException e) { }
        }
                                                                                          
        try {
            for (File appDir : getExternalFilesDirs(null)) {
                if (appDir == null) continue;
                File root = StorageRoots.fromAppFiles(appDir, getPackageName());
                if (root == null || !Environment.isExternalStorageRemovable(appDir)) continue;
                String state = Environment.getExternalStorageState(appDir);
                if (Environment.MEDIA_MOUNTED.equals(state) || Environment.MEDIA_MOUNTED_READ_ONLY.equals(state))
                    StorageRoots.addUnique(roots, root);
            }
        } catch (RuntimeException e) { }
        return roots;
    }

    private boolean askedRuntime = false;

    void requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 30 && !askedRuntime
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            askedRuntime = true;
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            return;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
                return;
            } catch (Throwable e) { }
            try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); return; } catch (Throwable e) { }
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        } catch (Throwable e) { }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (view != null) view.onResumeRefresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        effectsForeground = true; effectHandler.removeCallbacks(effectPoll); effectHandler.post(effectPoll);
        if (view != null) view.onResumeRefresh();
                                                                  
        if (Build.VERSION.SDK_INT >= 23 && !prefs.getBoolean("askedPhoneState", false)) {
            prefs.edit().putBoolean("askedPhoneState", true).apply();
            if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE}, 2);
        }
    }
}
