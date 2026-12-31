package ru.m65.player.r53beta;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.AudioTimestamp;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;

   
                                                         
                                                                                            
                                                                                          
                                                                                                        
                                                                                                    
                                              
                                                                                               
                                                                                        
                                                                                                     
   
class Playback {
    static final int REPEAT_GAP_MS = 510;
                                                                               
    static final int YAMAHA_DRAIN_PAD_MS = 60;
    static final int YAMAHA_DRAIN_MARGIN_MS = 20;
    static final int CHUNK = 1600;                                                                 
    static final int AHEAD_MS = 1000;                                                       
    static final int AUDIO_BUFFER_MS = 500;                                       
    static final int MAX_AUDIO_BUFFER_MS = 1000;                                                 
    static final int START_MS = 300;                                           

    static int normalizeBufferMs(int ms) {
        return ms == 250 || ms == 500 || ms == 750 || ms == 1000 ? ms : AUDIO_BUFFER_MS;
    }

    static int audioBufferBytes(int rate, int minimumBytes, int requestedMs) {
        return Math.max(minimumBytes, (int) (rate * (long) normalizeBufferMs(requestedMs) / 1000) * 2);
    }

    static int audioBufferBytesForChannels(int rate, int minimumBytes, int requestedMs, int channels) {
        if (channels != 1 && channels != 2) throw new IllegalArgumentException("channels must be mono or stereo");
        return Math.max(minimumBytes, (int) (rate * (long) normalizeBufferMs(requestedMs) / 1000)
                * channels * 2);
    }

    final MainActivity act;
    private Thread thread;
    private final Object folderTransition = new Object();
    private boolean folderStopInFlight;
    private String queuedAfterFolderStop;
    private MidiRestart queuedMidiRestart;
    private volatile byte[] midiSourceBytes;
    private volatile long midiOriginMs;
    private volatile long midiEffectOriginMs;
    private volatile SampledProgress midiSeekDisplay;
    SampledProgress pendingMidiProgress() { return midiSeekDisplay; }
    private final java.util.concurrent.atomic.AtomicLong midiSeekRequest = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.ExecutorService MIDI_SEEK_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(job -> {
                Thread worker = new Thread(job, "sgmp-midi-cut");
                worker.setDaemon(true);
                return worker;
            });
    private static final long MIDI_MAP_WAIT_MS=600;
    private static final java.util.concurrent.ExecutorService MIDI_MAP_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(job -> {
                Thread worker = new Thread(() -> {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    job.run();
                }, "sgmp-midi-map");
                worker.setDaemon(true);
                return worker;
            });
    private final MidiSeekPlanning midiPlanning = new MidiSeekPlanning(MIDI_MAP_EXECUTOR);

    private static final java.util.concurrent.ExecutorService MIDI_PCM_CAPTURE_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(job -> {
                Thread thread=new Thread(job,"sgmp-midi-pcm-capture");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY);
                return thread;
            });
    private static final int MIDI_PCM_FALLBACK_TIMEOUT_MS = 45000;
    private volatile int activeYamahaMidiCaptureRate;
    private static void disposeMidiPcm(MidiRestart restart) {
        if(restart!=null&&restart.pcm!=null)try{restart.pcm.close();}catch(java.io.IOException ignored){}
    }

    private static final class MidiRestart {
        final String path;
        final byte[] original;
        final MidiSeekSlice.Result slice;
        final int originalDuration;
        final long requestedMs;
        final boolean wasPaused;
        final int repairFlags;
        final YamahaMidiPcmSpool pcm;
        MidiRestart(String path, byte[] original, MidiSeekSlice.Result slice, int originalDuration, long requestedMs, boolean wasPaused, int repairFlags) {
            this(path,original,slice,originalDuration,requestedMs,wasPaused,repairFlags,null);
        }
        MidiRestart(String path, byte[] original, MidiSeekSlice.Result slice, int originalDuration,
                    long requestedMs, boolean wasPaused, int repairFlags, YamahaMidiPcmSpool pcm) {
            this.path=path; this.original=original; this.slice=slice; this.originalDuration=originalDuration;
            this.requestedMs=requestedMs; this.wasPaused=wasPaused; this.repairFlags=repairFlags; this.pcm=pcm;
        }
    }
    private volatile boolean stopFlag;

                           
    volatile String name = "";
    volatile String path = null;
    volatile boolean active = false;                                                        
    volatile boolean preparing = false;
    volatile int preparePct = 0;
    volatile boolean paused = false;
    volatile boolean wav = false;                                                                            
    volatile boolean yamahaMode = false;
    volatile String yamahaStage = "idle";
    volatile int durationMs = 0;
    volatile int rate = 32000;
    private volatile int midiRepairFlags;
    String midiRepairNotice() { return MidiRepairNotice.label(midiRepairFlags); }
    private byte[] readMidiForPlayback(String path) throws java.io.IOException {
        byte[] raw=act.readTrack(path);
        byte[] prepared=MidiSeekSlice.forPlayback(raw);
        midiRepairFlags|=MidiRepairNotice.restoredHeader(raw,prepared);
        return prepared;
    }
    volatile String mmfNotice = null;                                      
    volatile String error = null;
    volatile int stateVersion = 0;                                                                      
    volatile float speed = 0;                                           
    volatile int underruns = 0;                                                    
    volatile boolean boosted = false;                                              

    private volatile AudioTrack track;
    private final Object audioGate = new Object();
    private boolean ducked;
    private boolean liveBufferResize;                  
    private int minimumBufferBytes;                  
    private int trackChannels = 1;                  
    private volatile YamahaWorkerProcess yamahaProcess;
    private volatile Ma7Selector5WorkerProcess ma7Selector5Process;
    private volatile Ma7WarmWorkerProcess ma7WarmPlayback;
    private volatile long yamahaFramesWritten, yamahaExactFrames = -1;
    private volatile long yamahaRepStartFrames;
                                                                      
    private final Object ma7ClockLock = new Object();
    private long ma7ClockLastHead, ma7ClockLastSampleNs;
    private final Ma7MmfUiClock ma7MmfUiClock = new Ma7MmfUiClock();
    private volatile boolean ma7MmfUiFromSound;
    private volatile long ma7MmfUiBase, ma7MmfUiOnset = -1;
    private volatile int ma7MmfUiDurationMs;
    boolean usesMa7MmfSoundClock() { return ma7MmfUiFromSound; }
    private volatile SmafEffects smafEffects = SmafEffects.EMPTY;
    private volatile MidiVibration midiVibration = MidiVibration.EMPTY;

    private void readMidiVibration(byte[] original) {
        try { midiVibration = MidiVibration.parse(original); }
        catch (java.io.IOException | ArithmeticException unavailable) { midiVibration = MidiVibration.EMPTY; }
    }

    int smafEffectState() {
        if (!active || paused || stopFlag || seeking || !outputPrimed || track == null) return 0;
        MidiVibration vib = midiVibration;
        if (!yamahaMode) {
            if (!vib.hasEvents()) return 0;
            synchronized(lock) {
                if (seeking || paused || stopFlag || !outputPrimed || track == null) return 0;
                long pos=playAbs();
                long[] rep=repAt(pos);
                if (rep==null) return 0;
                long relative=pos-rep[0];
                if (relative<0 || (rep[1]>=0 && relative>=rep[1])) return 0;
                return vib.atFrame(relative + midiEffectOriginMs * rate / 1000L,rate) ? SmafEffects.VIB : 0;
            }
        }
        long relative = presentedYamahaHead() - yamahaRepStartFrames;
        if (relative < 0 || relative >= yamahaFramesWritten) return 0;
        if (vib.hasEvents()) return vib.atFrame(relative + midiEffectOriginMs * rate / 1000L,rate) ? SmafEffects.VIB : 0;
        if (relative == 0) return 0;
                                                                           
                                                                             
        long effectFrame = relative * 32000L / Math.max(1, rate);
        return smafEffects.outputState(effectFrame);
    }
    int smafEffectMask() { return smafEffectState() & (SmafEffects.VIB | SmafEffects.LED); }
    private volatile boolean outputPrimed;
    private float headsetGain = 1f;                                                                        

    private float outputGain() { return headsetGain * (ducked ? 0.2f : 1f); }

    private volatile YamahaStartupProfile yamahaProfile;
    private volatile int yamahaMidiMusicMs = -1;
                                                                                  
    private volatile ReferenceDuration referenceDuration;
    private final Ma7ReferenceDurationWorker referenceWorker;
    private Process launchReferenceWorker() throws java.io.IOException {
                                                                                 
        if (YamahaRuntimeCommand.remoteFactory == null)
            throw new java.io.IOException("Isolated MA-7 duration worker unavailable");
        YamahaRuntimeCommand command=YamahaRuntimeCommand.createMa7Duration(act.getFilesDir());
        return YamahaRuntimeCommand.start(command.argv,command.environment,command.workingDirectory,false);
    }

    private static int javaMidiFallback(byte[] original) {
        try { return YamahaPlaybackDuration.midiMusicMsForMa7(original); }
        catch (java.io.IOException | RuntimeException ignored) { return 0; }
    }
    private void measureMidiDisplay(byte[] original) {
        ReferenceDuration ref=referenceDuration;
        if(ref==null||ref.cancelled())return;
        try {
            int ms=YamahaPlaybackDuration.midiDisplayMs(original);
            if(ms>0)ref.acceptMidiScore(ms);
            else ref.fail(0);
        } catch(java.io.IOException|RuntimeException ignored) {
            ref.fail(0);
        }
        if(referenceDuration==ref&&!ref.cancelled()) stateVersion++;
    }
    private void requestReferenceDuration(ReferenceDuration ref, byte[] input, boolean midi) {
        if(ref==null)return;
        Thread query=new Thread(()->{
            int ms=-1;
            try {
                if(ref.cancelled())return;
                byte[] score=midi?input:YamahaPlaybackDuration.prepareTerminalMmfForMa7(YamahaPlaybackDuration.forMa7(input));
                ms=referenceWorker.query(score,midi,ref::cancelled);
            }catch(java.io.IOException | RuntimeException ignored) { }
            if(ref.cancelled())return;
            if(ms>0)ref.accept(ms);
            else ref.fail(midi?javaMidiFallback(input):0);
            if(!ref.cancelled()&&referenceDuration==ref){
                stateVersion++;
                act.runOnUiThread(()->{if(referenceDuration==ref&&active&&!ref.cancelled())act.updateService();});
            }
        },"ma7-reference-duration");
        query.setDaemon(true);query.start();
    }
    boolean hasReferenceDuration(){return referenceDuration!=null;}
    String referenceDurationSource(){ReferenceDuration ref=referenceDuration;return ref==null?null:ref.sourceLabel();}
    private int referenceDisplayMs(ReferenceDuration ref){
        int fallback=yamahaMode&&yamahaMidiMusicMs>0?yamahaMidiMusicMs:durationMs;
        return ref.displayMs(fallback);
    }

                                                                          
    private volatile long mmfTimingId;
    private void mmfTiming(String stage) {
        long id = mmfTimingId;
        if (AppDiagnostics.ENABLED && id != 0L) AppDiagnostics.i("SGMP-MMF-TIME",
                "id=" + id + " rate=" + rate + " stage=" + stage
                + " t=" + android.os.SystemClock.elapsedRealtimeNanos()
                + " prime_frames=" + (stage.equals("audio.play") ? primeFrames(rate) : 0));
    }

    private void setYamahaStage(String stage) {
        yamahaStage = stage;
        YamahaStartupProfile profile = yamahaProfile;
        if (profile != null) profile.mark(stage);
        AppDiagnostics.i("SGMP-Yamaha", "stage=" + stage);
    }

    private void updateOutputGain() {                  
        if (track != null) try { track.setVolume(outputGain()); } catch (RuntimeException e) { }
    }

    void setHeadsetGain(int q16) {
        synchronized (audioGate) {
            headsetGain = Math.max(0, Math.min(65536, q16)) / 65536f;
            updateOutputGain();
        }
    }

    void setDucked(boolean value) {
        synchronized (audioGate) {
            ducked = value;
            updateOutputGain();
        }
    }

                                                                                       
                                                                 
    private int resizeBuffer(AudioTrack t, int requestedMs) {
        if (android.os.Build.VERSION.SDK_INT < 24) return -1;
        int wanted = audioBufferBytesForChannels(rate, minimumBufferBytes, requestedMs, trackChannels)
                / (2 * trackChannels);
        try {
            int actual = t.setBufferSizeInFrames(wanted);
            if (actual <= 0) return -1;
            actualBufferFrames = actual;
            try { actualBufferCapacityFrames = t.getBufferCapacityInFrames(); } catch (RuntimeException ignored) { }
            return actual;
        } catch (RuntimeException e) { return -1; }
    }

                                                                              
                                                                        
    int applyAudioBufferMs() {
        synchronized (audioGate) {
            AudioTrack t = track;
            if (t == null || stopFlag) return 0;
            if (!liveBufferResize) return -1;
            int frames = resizeBuffer(t, act.audioBufferMs);
            return frames > 0 ? Math.max(1, (int) (frames * 1000L / rate)) : -1;
        }
    }

    private int primeFrames(int srate) {
                                                                           
                                                                        
                                                                             
                                                                 
        int wanted = yamahaMode && srate == 48000 ? srate / 2 : srate / 4;
        return Math.max(1, Math.min(wanted, actualBufferFrames));
    }

    private void playIfAllowed(AudioTrack t) {
        synchronized (audioGate) {
            if (!paused && !seeking && outputPrimed && !stopFlag && t == track) {
                t.play();
                mmfTiming("audio.play");
                if (yamahaMode) {
                    setYamahaStage("AudioTrack started");
                    YamahaStartupProfile profile = yamahaProfile;
                    if (profile != null) {
                        profile.audioStarted();
                        if (rate == 48000) auditMa7Output(t, profile);
                    }
                }
            }
        }
    }

                                                                             
                                                                           
    private void auditMa7Output(final AudioTrack watched, final YamahaStartupProfile log) {
        if (!AppDiagnostics.ENABLED) return;
        final int prime = primeFrames(48000);
        Thread observer = new Thread(() -> {
            try {
                for (int i = 0; i < 6; i++) {
                    if (watched != track || stopFlag) break;
                    try {
                        long head = watched.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                        AudioTimestamp ts = new AudioTimestamp();
                        boolean valid = watched.getTimestamp(ts);
                        long presented = valid ? ts.framePosition : -1;
                        long lag = valid && presented <= head
                                ? (head - presented) * 1000L / 48000L : -1;
                        log.mark("MA7_ANDROID_OUTPUT check_ms=" + (i * 400)
                                + " raw_head_ms=" + head * 1000L / 48000L
                                + " presented_ms=" + (valid ? presented * 1000L / 48000L : -1)
                                + " reported_latency_ms=" + lag
                                + " underruns=" + watched.getUnderrunCount()
                                + " primed_ms=" + prime * 1000L / 48000L
                                + " queued_frames=" + Math.max(0L, yamahaFramesWritten - head));
                    } catch (Throwable ex) {
                        log.mark("MA7_ANDROID_OUTPUT inspection unavailable: " + ex.getClass().getSimpleName());
                    }
                    if (i < 5) Thread.sleep(400);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally { log.publish(); }
        }, "ma7-android-output-audit");
        observer.setDaemon(true);
        observer.start();
    }

    private boolean waitUntilUnpaused() {
        synchronized (lock) {
            while (paused && !stopFlag && !seeking && error==null) {
                try { lock.wait(50); } catch (InterruptedException e) { return false; }
            }
        }
        return !stopFlag;
    }
                                                                                                   
    private final ArrayList<short[]> chunks = new ArrayList<short[]>();
                                                                                                       
    private final Object lock = new Object();
    private long listStart = 0;                                         
    private volatile long rendered = 0;                                                
    private volatile boolean renderDone = false;                                  
    private final ArrayList<long[]> reps = new ArrayList<long[]>();                                  
    private long writePos = 0;                                              
    private long markHead = 0, markPos = 0;                                        
    private volatile long seekReqMs = -1;
                                                                              
    private volatile PcmMidiJump pcmMidiJump;
    private static final class PcmMidiJump {
        final long request, frame, deadline=System.nanoTime()+850_000_000L;
        final AudioTrack track;
        final long[] repetition;
        PcmMidiJump(long request, long frame, AudioTrack track, long[] repetition) {
            this.request=request; this.frame=frame; this.track=track; this.repetition=repetition;
        }
    }
    private boolean pcmMidiReady() {
        PcmMidiJump p=pcmMidiJump;
        return p!=null && DspMidiPcmSeek.availability(p.frame,rendered,renderDone,p.deadline-System.nanoTime())!=0;
    }
    private boolean pcmMidiRenderMore() {
        PcmMidiJump p=pcmMidiJump;
        return p!=null && p.request==midiSeekRequest.get() && DspMidiPcmSeek.availability(p.frame,rendered,renderDone,p.deadline-System.nanoTime())==0;
    }
    private boolean waitDspWriter() {
        synchronized (lock) {
            while (paused && !stopFlag && !seeking && !pcmMidiReady() && error==null) {
                try { lock.wait(50); } catch (InterruptedException e) { return false; }
            }
        }
        return !stopFlag;
    }

    private boolean queuePcmMidiJump(AudioTrack requestedTrack, String requestedPath, long request, long target) {
        synchronized(lock) {
            if (request!=midiSeekRequest.get() || yamahaMode || seeking || requestedTrack!=track
                    || !requestedPath.equals(path) || !canSeek()) return false;
            long[] rep=repAt(playAbs());
            if(rep==null) return false;
            long limit=renderDone?rendered:DspMidiPcmSeek.lookAheadEnd(rendered,rate);
            long frame=DspMidiPcmSeek.targetFrame(target,midiOriginMs,rate,rep[0],rep[1],listStart,limit);
            if(frame<0) return false;
            pcmMidiJump=new PcmMidiJump(request,frame,requestedTrack,rep);
            lock.notifyAll();
            return true;
        }
    }

    private boolean applyPcmMidiJump(AudioTrack output) {
        synchronized(audioGate) {
            synchronized(lock) {
                PcmMidiJump jump=pcmMidiJump;
                if(jump==null) return false;
                pcmMidiJump=null;
                if(jump.request!=midiSeekRequest.get() || jump.track!=output || output!=track || stopFlag)
                    return false;
                if(jump.repetition!=repAt(jump.frame) || jump.frame<listStart ||
                        DspMidiPcmSeek.availability(jump.frame,rendered,renderDone,jump.deadline-System.nanoTime())!=1) {
                    midiSeekDisplay=null;
                    stateVersion++;
                    act.runOnUiThread(() -> {
                        if(jump.request==midiSeekRequest.get() && track==output && !stopFlag)
                            android.widget.Toast.makeText(act, "Звук для этой точки ещё не готов",
                                    android.widget.Toast.LENGTH_SHORT).show();
                        act.updateService();
                    });
                    return false;
                }
                output.pause();
                output.flush();
                outputPrimed=false;
                markHead=headPos();
                markPos=writePos=jump.frame;
                if(jump.request==midiSeekRequest.get()) midiSeekDisplay=null;
                stateVersion++;
                lock.notifyAll();
            }
        }
        act.runOnUiThread(() -> act.updateService());
        return true;
    }
    private static final AtomicLong NEXT_EPOCH = new AtomicLong();
    private long seekEpoch, dispatchEpoch, dispatchSamples, handledEpoch, doneEpoch, donePosition;
    private long exactLength = -1;                                                                   
    private long frozenMs;
    private SampledProgress frozenProgress;
    volatile boolean seeking;
    volatile long seekCacheBytes, lastSeekMs, totalSeekMs;
    volatile int actualBufferFrames, actualBufferCapacityFrames;
    private long seekStartedNs;
    volatile int seekCacheCount, cancelledSeeks;
    boolean canSeek() {
        if (!active || preparing || track == null || stopFlag) return false;
        if (PlayerLayout.isMidiName(name)) return midiSourceBytes != null && mediaLengthMs() > 0;
        return !yamahaMode;
    }
    long mediaLengthMs() {
        SampledProgress pending = midiSeekDisplay;
        if (pending != null) return pending.durationMs;
        ReferenceDuration ref=referenceDuration;
        if(ref!=null)return referenceDisplayMs(ref);
        synchronized (lock) { return exactLength >= 0 ? (exactLength * 1000L + rate - 1) / rate : durationMs; }
    }

    private final YamahaWarmPool warmPool, ma7Pool;
    private Ma7WarmPool ma7PersistentPool;
    private volatile YamahaWarmWorker warmStarting;
    Playback(MainActivity a) {
        act = a;
        referenceWorker = new Ma7ReferenceDurationWorker(this::launchReferenceWorker);
        warmPool = new YamahaWarmPool(opened -> {
            YamahaStartupProfile profile = new YamahaStartupProfile(act, "MMF_PREWARM", act.audioBufferMs);
            try {
                profile.mark("prewarm installing runtime and worker");
                YamahaRuntimeInstaller.ensureWarmWorker(act);
                profile.mark("prewarm launch BOX64_DYNAREC=1");
                YamahaRuntimeCommand base = YamahaRuntimeCommand.createWarm(act.getFilesDir());
                YamahaWarmWorker worker;
                try {
                    YamahaRuntimeCommand tuned = base.tunedStartup();
                    profile.mark(tuned.startupDescription());
                    worker = YamahaWarmWorker.start(tuned, profile::mark, opened, 15000);
                    profile.mark("prewarm tuned ready " + tuned.startupDescription());
                } catch (java.io.IOException tuningFailure) {
                    profile.mark("prewarm tuning failed; baseline retry: " + compactYamahaFailure(tuningFailure));
                    worker = YamahaWarmWorker.start(base, profile::mark, opened);
                    profile.mark("prewarm baseline ready");
                }
                profile.mark("prewarm ready (DLLs loaded; no audio)");
                                                                              
                                                                            
                ma7PersistentPool.warm();
                return worker;
            } catch (java.io.IOException e) { profile.mark("prewarm failed: " + compactYamahaFailure(e)); throw e; }
            finally { profile.publish(); }
        });
        ma7Pool = new YamahaWarmPool(opened -> {
            YamahaStartupProfile profile = new YamahaStartupProfile(act, "MMF_MA7_PREWARM", act.audioBufferMs);
            java.io.File stage = new java.io.File(act.getFilesDir(),
                    "yamaha/rootfs/home/xuser/.wine/drive_c/atsma7/ma7-startup-stage.txt");
            boolean freshStage = false;
            try {
                YamahaRuntimeInstaller.ensureMa7Worker(act);
                freshStage = !stage.exists() || stage.delete();
                profile.mark("MA-7 startup stage file " + (freshStage ? "armed" : "could not reset"));
                YamahaRuntimeCommand command = YamahaRuntimeCommand.createMa7Warm(act.getFilesDir()).tunedMa7Startup();
                profile.mark(command.startupDescription());
                YamahaWarmWorker w = YamahaWarmWorker.start(command, profile::mark, opened, 45000);
                profile.mark("MA-7 ready received by Android");
                return w;
            } catch (java.io.IOException e) {
                recordMa7Failure(profile, e);
                throw e;
            } finally {
                if (freshStage) {
                    if (!stage.isFile()) profile.mark("MA-7 worker stage file absent");
                    else try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(stage))) {
                        for (int i=0;i<12;++i) {
                            String line=reader.readLine();
                            if (line==null) break;
                            profile.mark("MA-7 guest stage: " + line);
                        }
                    } catch (java.io.IOException e) {
                        profile.mark("MA-7 worker stage file read failed: " + e);
                    }
                }
                profile.publish();
            }
        });
        ma7PersistentPool = new Ma7WarmPool(() -> {
            YamahaStartupProfile profile = new YamahaStartupProfile(act, "MMF_MA7_PREWARM", act.audioBufferMs);
            try {
                profile.mark("installing isolated MA-7 prefix and persistent worker");
                YamahaRuntimeInstaller.ensureMa7Worker(act);
                YamahaRuntimeCommand command = YamahaRuntimeCommand.createMa7Persistent(act.getFilesDir())
                        .tunedMa7Startup();
                profile.mark(command.startupDescription());
                Ma7WarmWorkerProcess worker = Ma7WarmWorkerProcess.start(command.argv,
                        command.environment, command.workingDirectory);
                profile.mark("RDY7 persistent MA-7 Worker ready");
                return worker;
            } catch (java.io.IOException e) {
                profile.mark("MA-7 isolated prewarm failed: " + compactYamahaFailure(e));
                throw e;
            } finally { profile.publish(); }
        });
    }
    void warmYamaha() { warmPool.warm(); }
    void warmMa7() { ma7PersistentPool.warm(); }
    void closeYamaha() { referenceWorker.close(); warmPool.close(); ma7Pool.close(); ma7PersistentPool.close(); }
    YamahaWarmWorker acquireYamahaForExport(java.util.function.BooleanSupplier cancel) throws java.io.IOException {
        return warmPool.acquire(cancel);
    }
    void replenishYamahaAfterExport() { warmPool.replenish(); }
    Ma7WarmWorkerProcess acquireMa7ForExport(java.util.function.BooleanSupplier cancel) throws java.io.IOException {
        return ma7PersistentPool.acquire(cancel);
    }
    void replenishMa7AfterExport() { ma7PersistentPool.replenish(); }
    boolean awaitExportIdle(java.util.function.BooleanSupplier cancel) throws InterruptedException {
        while (!cancel.getAsBoolean()) {
            synchronized (folderTransition) {
                if (!folderStopInFlight) return true;
            }
            Thread.sleep(25);
        }
        return false;
    }

    boolean isActive() { return active; }

    boolean footerShowsPlay() {
        synchronized(folderTransition) {
            Thread current=thread;
            return FooterArtwork.showPlay(active,preparing,paused,
                    folderStopInFlight,current!=null && current.isAlive());
        }
    }

    private long headPos() {
        AudioTrack t = track;
        if (t == null) return 0;
        try { return t.getPlaybackHeadPosition() & 0xFFFFFFFFL; } catch (Throwable e) { return 0; }
    }

       
                                                                            
                                                                                 
                                                                              
                                                             
                                                                           
                                                                             
       
    static long ma7ProjectedHead(long raw, long last, long lastReadNs,
                                 long tsFrame, long tsNs, long nowNs,
                                 int sampleRate, boolean paused) {
        long estimate = raw;
        if (tsFrame >= 0 && tsFrame <= raw && tsNs > 0) {
            long ageNs = nowNs - tsNs;
            if (ageNs >= 0 && ageNs <= 1000000000L) {
                long projection = paused ? tsFrame
                        : tsFrame + ageNs * (long) sampleRate / 1000000000L;
                estimate = Math.min(raw, projection);
            }
        } else if (lastReadNs > 0 && last > 0) {
                                                                           
                                                                       
            long gapNs = nowNs - lastReadNs;
            if (gapNs >= 0 && gapNs <= 1000000000L) {
                long extrapolated = paused ? last
                        : last + gapNs * (long) sampleRate / 1000000000L;
                estimate = Math.min(raw, extrapolated);
            }
        }
        return Math.max(last, Math.max(0L, estimate));
    }

    private long presentedYamahaHead() {
        long raw = headPos();
        if (!yamahaMode || rate != 48000 || !outputPrimed) return raw;
        AudioTrack t = track;
        if (t == null) return raw;
        synchronized (ma7ClockLock) {
            long tsFrame = -1, tsNs = -1;
            try {
                AudioTimestamp ts = new AudioTimestamp();
                if (t.getTimestamp(ts)) {
                    tsFrame = ts.framePosition;
                    tsNs = ts.nanoTime;
                }
            } catch (Throwable ignored) { }
            long nowNs = System.nanoTime();
            long position = ma7ProjectedHead(raw, ma7ClockLastHead,
                    ma7ClockLastSampleNs, tsFrame, tsNs, nowNs, rate, paused);
            ma7ClockLastHead = position;
            ma7ClockLastSampleNs = nowNs;
            return position;
        }
    }

                                                                
    private long playAbs() {
        return markPos + Math.max(0, headPos() - markHead);
    }

                                                                              
    private long[] repAt(long pos) {
        long[] r = null;
        for (long[] x : reps) { if (x[0] <= pos) r = x; else break; }
        return r;
    }

                                                 
    long elapsedMs() {
        if (track == null) return 0;
        if (yamahaMode) {
            long rel = Math.max(0, presentedYamahaHead() - yamahaRepStartFrames);
            if (yamahaExactFrames >= 0) rel = Math.min(rel, yamahaExactFrames);
            long ms = rel * 1000L / rate;
            return yamahaMidiMusicMs >= 0 ? Math.min(ms, yamahaMidiMusicMs) : ms;
        }
        long rel;
        synchronized (lock) {
            if (seeking) return frozenMs;
            long pos = playAbs();
            long[] r = repAt(pos);
            if (r == null) return 0;
            rel = pos - r[0];
            if (r[1] >= 0 && rel > r[1]) rel = r[1];
        }
        return Math.max(0, rel * 1000L / rate);
    }

                                                                                   
    long lengthMs() {
        ReferenceDuration ref=referenceDuration;
        if(ref!=null)return referenceDisplayMs(ref);
        if (yamahaMode) return yamahaMidiMusicMs >= 0 ? yamahaMidiMusicMs : durationMs;
                                                                                                      
                                                                                             
        if (wav && durationMs > 0) return durationMs;
        synchronized (lock) {
            long[] r = track != null ? repAt(playAbs()) : null;
            if (r != null && r[1] >= 0) return r[1] * 1000L / rate;
        }
        return durationMs;
    }

                                                                                      
                                                                                      
       
    private long ma7MmfPresentedFromOnset() {
            AudioTrack t = track;
            long base = ma7MmfUiBase, onset = ma7MmfUiOnset;
            long played = 0;
            if (t != null && outputPrimed && onset >= base) {
                try {
                    AudioTimestamp ts = new AudioTimestamp();
                    boolean valid = t.getTimestamp(ts);
                    long raw = t.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                    played = ma7MmfUiClock.sample(base, onset, raw,
                            valid ? ts.framePosition : -1, valid ? ts.nanoTime : -1,
                            System.nanoTime(), paused);
                } catch (RuntimeException ignored) { }
            }
            return played;
    }
    long ma7MmfReelElapsedMs(){return ma7MmfPresentedFromOnset()*1000L/48000;}
    private long rawMediaElapsedMs(){
        if(referenceDuration!=null&&yamahaMode){
            long frames=track!=null?Math.max(0,presentedYamahaHead()-yamahaRepStartFrames):0;
            if(yamahaExactFrames>=0)frames=Math.min(frames,yamahaExactFrames);
            return frames*1000L/Math.max(1,rate);
        }
        return elapsedMs();
    }
    long mediaElapsedMs() {
        SampledProgress pending = midiSeekDisplay;
        if (pending != null) return pending.elapsedMs;
        ReferenceDuration ref = referenceDuration;
        long elapsed = rawMediaElapsedMs();
        return ref != null && PlayerLayout.isMidiName(name)
                ? MidiTimeline.position(midiOriginMs, elapsed, referenceDisplayMs(ref)) : elapsed;
    }

    Object midiSeekToken() {
        AudioTrack current = track;
        return current != null && canSeek() && PlayerLayout.isMidiName(name)
                && referenceDuration != null && mediaLengthMs() > 0 ? current : null;
    }

    boolean seekMidiFromBar(Object token, long targetMs) {
        synchronized (lock) {
            if (token == null || token != midiSeekToken()) return false;
            seekMs(MidiTimeline.position(targetMs, 0, mediaLengthMs()));
            return true;
        }
    }

    SampledProgress sampledProgress() {
        SampledProgress pending = midiSeekDisplay;
        if (pending != null) return pending;
        ReferenceDuration ref=referenceDuration;
        if (ref != null && PlayerLayout.isMidiName(name)) {
            synchronized (lock) { if (seeking && frozenProgress != null) return frozenProgress; }
            return SampledProgress.midiClock(midiOriginMs, rawMediaElapsedMs(), referenceDisplayMs(ref));
        }
        if(ref!=null){
                                                                                  
                                                                                  
            return SampledProgress.referenceClock(mediaElapsedMs(),referenceDisplayMs(ref));
        }
        if (ma7MmfUiFromSound) {
            return SampledProgress.soundClock(ma7MmfPresentedFromOnset(), ma7MmfUiDurationMs, yamahaExactFrames >= 0);
        }
        if (yamahaMode) {
            long played = track != null ? Math.max(0, presentedYamahaHead() - yamahaRepStartFrames) : 0;
            if (yamahaMidiMusicMs >= 0) {
                long nominal = (yamahaMidiMusicMs * (long) rate + 999) / 1000;
                return SampledProgress.of(rate, yamahaMidiMusicMs, false, played, nominal, yamahaFramesWritten, -1);
            }
            int published = durationMs;
            long plannedFrames = published * (long) rate / 1000;
            return SampledProgress.of(rate, published, false, played,
                    yamahaExactFrames >= 0 ? plannedFrames : -1,
                    Math.min(yamahaFramesWritten, plannedFrames), -1);
        }
        synchronized (lock) {
            if(seeking && frozenProgress!=null) return frozenProgress;
            long pos = track != null ? playAbs() : 0;
            long[] r = repAt(pos);
            long rel = r == null ? 0 : Math.max(0, pos - r[0]);
            long exact = r == null ? -1 : r[1];
            long available = r == null ? 0 : Math.max(0, rendered - r[0]);
            long previous = reps.isEmpty() ? -1 : reps.get(0)[1];
                                                                        
            return SampledProgress.of(rate, durationMs, rate == 16000, rel, exact, available, previous);
        }
    }

    void togglePause() { setPaused(!paused); }

    void setPaused(boolean p) {
        if (!active) { if (p) act.releaseAudioFocus(); return; }
        if (!p && !act.takeAudioFocus()) { p = true; }
        synchronized (audioGate) {
            paused = p;
            AudioTrack t = track;
            if (t != null) {
                try { if (p) t.pause(); else playIfAllowed(t); } catch (RuntimeException e) { }
            }
        }
        if (p) act.releaseAudioFocus();
        synchronized (lock) { lock.notifyAll(); }
        stateVersion++;
    }

    private void seekMidiSlice(long ms) {
        final AudioTrack requestTrack = track;
        final byte[] source = midiSourceBytes;
        final String requestPath = path;
        final int fullDuration = (int)mediaLengthMs();
        if (requestTrack == null || source == null || requestPath == null || fullDuration <= 0) return;
        final long target = MidiTimeline.position(ms, 0, fullDuration);
        final long request;
        synchronized(lock) {
            request = midiSeekRequest.incrementAndGet();
                                                                           
            pcmMidiJump=null;
            midiSeekDisplay = SampledProgress.midiClock(target, 0, fullDuration);
            stateVersion++;
        }
        final int captureRate=activeYamahaMidiCaptureRate;
        final long mapDeadline = System.nanoTime()
                + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(MIDI_MAP_WAIT_MS);
        final boolean dspSeek = !yamahaMode;
        final java.util.concurrent.Future<MidiSeekSlice.Plan> map = midiPlanning.prime(source,dspSeek);
        MIDI_SEEK_EXECUTOR.execute(() -> {
            if (request != midiSeekRequest.get()) return;
            final MidiSeekSlice.Result clipped;
            try {
                if (target == 0) clipped = new MidiSeekSlice.Result(source, 0);
                else {
                    clipped = MidiSeekPlanning.await(map, mapDeadline).at(target);
                }
                if (Math.abs(clipped.originMs - target) > 5)
                    throw new java.io.IOException("MIDI tick too coarse for seek");
            }
            catch (java.io.IOException | RuntimeException | java.util.concurrent.ExecutionException
                    | java.util.concurrent.TimeoutException | InterruptedException unsupported) {
                final boolean timedOut = unsupported instanceof java.util.concurrent.TimeoutException;
                if(!timedOut && !(unsupported instanceof InterruptedException) && captureRate>0
                        && request==midiSeekRequest.get() && !stopFlag
                        && fullDuration*4L*captureRate/1000L <= 60L*1024*1024) {
                    act.runOnUiThread(()->{
                        if(request==midiSeekRequest.get()) {
                            midiSeekDisplay=null;stateVersion++;act.updateService();
                        }
                    });
                    MIDI_PCM_CAPTURE_EXECUTOR.execute(()->{
                        if(!prepareYamahaMidiFallback(request,requestTrack,requestPath,source,fullDuration,target,captureRate))
                            reportMidiSeekFailure(request,requestTrack,requestPath,target,false);
                    });
                } else reportMidiSeekFailure(request,requestTrack,requestPath,target,timedOut);
                return;
            }
            act.runOnUiThread(() -> {
                if (request != midiSeekRequest.get()) return;
                if (requestTrack != track || !requestPath.equals(path) || !canSeek()
                        || (clipped.dspOnly && MidiEngineChoice.usesYamaha(act.midiEngineChoice))) {
                    midiSeekDisplay = null;
                    stateVersion++;
                    act.updateService();
                    return;
                }
                stopFolderAsync(new MidiRestart(requestPath, source, clipped, fullDuration, target, paused, midiRepairFlags));
                act.updateService();
            });
        });
    }

    private void reportMidiSeekFailure(long request,AudioTrack requestTrack,String requestPath,long target,boolean timedOut) {
                act.runOnUiThread(() -> {
                    if (request == midiSeekRequest.get()) {
                        if (queuePcmMidiJump(requestTrack, requestPath, request, target)) return;
                        midiSeekDisplay = null;
                        stateVersion++;
                        if (requestTrack == track && requestPath.equals(path))
                            android.widget.Toast.makeText(act, timedOut ? "MIDI ещё разбирается, попробуй снова"
                                    : "Эта точка MIDI пока недоступна для перемотки",
                                    android.widget.Toast.LENGTH_SHORT).show();
                        act.updateService();
                    }
                });
    }

    private boolean prepareYamahaMidiFallback(long request,AudioTrack requestTrack,String requestPath,
                                              byte[] source,int duration,long target,int captureRate) {
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(MIDI_PCM_FALLBACK_TIMEOUT_MS);
        java.util.function.BooleanSupplier stale=()->request!=midiSeekRequest.get()||stopFlag
                || requestTrack!=track||!requestPath.equals(path)||activeYamahaMidiCaptureRate!=captureRate
                || System.nanoTime()-deadline>=0;
        YamahaMidiPcmSpool spool=null;
        try {
            if(stale.getAsBoolean())return false;
            spool=new YamahaMidiPcmSpool(act.getCacheDir(),captureRate);
            if(captureRate==48000) YamahaMp3Export.captureMa7Midi(act,source,spool,stale);
            else YamahaMp3Export.captureMa5Midi(act,source,spool,stale);
            if(!spool.awaitComplete(spool.frameAt(target),0,stale))return false;
            final YamahaMidiPcmSpool candidate=spool;
            act.runOnUiThread(()->{
                MidiRestart restart=new MidiRestart(requestPath,source,new MidiSeekSlice.Result(source,target),
                        duration,target,paused,midiRepairFlags,candidate);
                if(stale.getAsBoolean()||!canSeek()||(act.converter!=null&&act.converter.running)) {
                    disposeMidiPcm(restart);
                    if(request==midiSeekRequest.get()){midiSeekDisplay=null;stateVersion++;act.updateService();}
                    return;
                }
                midiSeekDisplay=SampledProgress.midiClock(target,0,duration);
                stateVersion++;
                stopFolderAsync(restart);
                act.updateService();
            });
            spool=null;
            return true;
        }catch(java.io.IOException|RuntimeException failure){
            return false;
        }finally{
            if(spool!=null)try{spool.close();}catch(java.io.IOException ignored){}
        }
    }

    private boolean playPreparedYamahaMidi(AudioTrack output,YamahaMidiPcmSpool spool,long target)
            throws java.io.IOException {
        YamahaAudioSink sink=new YamahaAudioSink(output,spool.rate,true);
        long frame=spool.frameAt(target);
        while(!stopFlag) {
            if(!waitUntilUnpaused())return false;
            byte[] pcm=spool.read(frame,640);
            if(pcm==null){yamahaExactFrames=sink.musicBytesSubmitted/4;return sink.drain();}
            if(pcm.length==0)throw new java.io.IOException("incomplete MIDI PCM after committed seek");
            if(!sink.write(pcm,true))return false;
            frame+=pcm.length/4;
            if(outputPrimed&&preparing){preparing=false;stateVersion++;}
        }
        return false;
    }

    void seekMs(long ms) {
        if (PlayerLayout.isMidiName(name)) {
            if (canSeek()) seekMidiSlice(ms);
            return;                                                                  
        }
        synchronized (lock) {
            if (!canSeek()) return;
            if (!seeking) {
                frozenProgress=sampledProgress();
                long abs = playAbs(); long[] rep = repAt(abs);
                frozenMs = rep == null ? 0 : Math.max(0, abs-rep[0])*1000L/rate;
                if (rep != null && rep[1]>=0) frozenMs=Math.min(frozenMs,rep[1]*1000L/rate);
            } else cancelledSeeks++;
            seeking=true; seekStartedNs=System.nanoTime();
            seekReqMs=Math.max(0,Math.min(ms,(long)Integer.MAX_VALUE));
            seekEpoch=NEXT_EPOCH.incrementAndGet();
            MainActivity.nSeekEpoch(seekEpoch);                                 
            lock.notifyAll();
        }
        stateVersion++;
    }

    private volatile String stoppedDurationPath;
    private volatile SampledProgress stoppedDuration = SampledProgress.EMPTY;
    SampledProgress stoppedProgressFor(String selectedPath) {
        return selectedPath != null && selectedPath.equals(stoppedDurationPath)
                ? stoppedDuration : SampledProgress.EMPTY;
    }
    void stopKeepDurationAsync() {
        if (active && path != null && !stopFlag) {
            SampledProgress snapshot = sampledProgress().stopped();
            if (snapshot.hasDisplayDuration()) {
                stoppedDuration = snapshot;
                stoppedDurationPath = path;
            }
        }
        stopFolderAsync();
    }

    void stopFolderAsync() { stopFolderAsync(null); }

    private void stopFolderAsync(MidiRestart midiRestart) {
        synchronized(folderTransition) {
            queuedAfterFolderStop = null;
            disposeMidiPcm(queuedMidiRestart);
            queuedMidiRestart = midiRestart;
            if (midiRestart == null) midiSeekDisplay = null;
            if(folderStopInFlight)return;
            folderStopInFlight = true;
            ReferenceDuration ref=referenceDuration;
            if(ref!=null)ref.cancel();
            stopFlag = true;
        }
        Thread stopThread=new Thread(()->{
            try { stopNow(midiRestart != null); }
            finally {
                act.runOnUiThread(()->{
                    String next;
                    MidiRestart restart;
                    synchronized(folderTransition) {
                        next=queuedAfterFolderStop;
                        restart=queuedMidiRestart;
                        queuedAfterFolderStop=null;
                        queuedMidiRestart=null;
                        folderStopInFlight=false;
                    }
                    if (!act.isFinishing() && !act.isDestroyed()) {
                        if (next != null) {disposeMidiPcm(restart);start(next);}
                        else if (restart != null) start(restart.path, restart);
                    } else disposeMidiPcm(restart);
                    if(!act.isFinishing() && !act.isDestroyed())act.updateService();
                });
            }
        },"sgmp-folder-stop");
        stopThread.start();
    }

    void stop() {
        synchronized(folderTransition) {
            if(folderStopInFlight) { queuedAfterFolderStop=null; disposeMidiPcm(queuedMidiRestart); queuedMidiRestart=null; midiSeekDisplay=null; return; }
        }
        stopNow();
    }

    private void stopNow() { stopNow(false); }

    private void stopNow(boolean keepMidiSeekDisplay) {
        midiSeekRequest.incrementAndGet();
        if (!keepMidiSeekDisplay) {
            midiSeekDisplay = null;
            midiPlanning.clear();
        }
        mmfTiming("stop.request");
        ReferenceDuration ref=referenceDuration;
        if(ref!=null)ref.cancel();
        Thread t = thread;
        synchronized (audioGate) {
            mmfTiming("stop.audio_gate");
            stopFlag = true;
            if (track != null) try { track.pause(); } catch (RuntimeException e) { }
        }
        mmfTiming("stop.pause.done");
        Ma7Selector5WorkerProcess selector5 = ma7Selector5Process;
        if (selector5 != null) selector5.requestStop();
        Ma7WarmWorkerProcess ma7Warm = ma7WarmPlayback;
        if (ma7Warm != null && !ma7Warm.cancelBeforeTrackReady()) {
            ma7Warm.requestStop();
            mmfTiming("stop.ma7.requested");
        }
        YamahaWorkerProcess worker = yamahaProcess;
        if (worker != null) worker.close();
        YamahaWarmWorker starting = warmStarting;
        if (starting != null) starting.cancelStartup();
        act.releaseAudioFocus();
        synchronized (lock) {
            if (!yamahaMode) MainActivity.nSeekEpoch(NEXT_EPOCH.incrementAndGet());
            lock.notifyAll();
        }
        if (t != null) {
            try { t.join(); } catch (InterruptedException e) { }
        }
        mmfTiming("stop.joined");
        if (!keepMidiSeekDisplay) midiPlanning.clear();                                      
        mmfTimingId = 0L;
        thread = null;
        active = false;
        preparing = false;
        paused = false;
        seeking = false; outputPrimed=false;
        synchronized (ma7ClockLock) { ma7ClockLastHead=0; ma7ClockLastSampleNs=0; }
        stateVersion++;
    }

    void start(final String p) { start(p, null); }

    private void start(final String p, final MidiRestart restart) {
        synchronized(folderTransition) {
            if (act.converter != null && act.converter.running) { disposeMidiPcm(restart); return; }
            if(folderStopInFlight) { queuedAfterFolderStop=p; disposeMidiPcm(queuedMidiRestart); queuedMidiRestart=null; disposeMidiPcm(restart); midiSeekDisplay=null; return; }
        }
        stopNow(restart != null);
        midiOriginMs = restart == null ? 0 : restart.requestedMs;
        midiEffectOriginMs = restart == null ? 0 : restart.slice.originMs;
        midiSourceBytes = restart == null ? null : restart.original;
        stopFlag = false;
        path = p;
        name = MainActivity.displayName(p);
        wav = PlayerLayout.showProgress(false, false, name, act.usesYamahaMidi());
        yamahaMode = false;
        activeYamahaMidiCaptureRate=0;
        yamahaProcess = null;
        yamahaProfile = null;
        yamahaMidiMusicMs = -1;
        yamahaFramesWritten = 0;
        yamahaExactFrames = -1;
        yamahaRepStartFrames = 0;
        ma7MmfUiFromSound = PlayerLayout.isYamahaName(name) && act.mmfMa7;
        ma7MmfUiBase = 0;
        ma7MmfUiOnset = -1;
        ma7MmfUiDurationMs = 0;
        ma7MmfUiClock.reset();
        synchronized (ma7ClockLock) { ma7ClockLastHead=0; ma7ClockLastSampleNs=0; }
        smafEffects = SmafEffects.EMPTY;
        midiVibration = MidiVibration.EMPTY;
        error = null;
        mmfNotice = null;
        midiRepairFlags = restart==null ? 0 : restart.repairFlags;
        boolean granted = (restart == null || !restart.wasPaused) && act.takeAudioFocus();
        active = true;
        paused = !granted;
        preparing = true;
        preparePct = 0;
        durationMs = 0;
        int referenceFormat=TrackScanner.format(name);
        referenceDuration=referenceFormat==TrackScanner.MIDI||referenceFormat==TrackScanner.MMF?new ReferenceDuration():null;
        if (restart != null && referenceDuration != null) referenceDuration.acceptMidiScore(restart.originalDuration);
        seekReqMs = -1;
        speed = 0;
        underruns = 0;
        boosted = false;
        synchronized (lock) {
            chunks.clear(); reps.clear(); listStart = 0; rendered = 0; renderDone = false;
            writePos = 0; markHead = 0; markPos = 0; pcmMidiJump=null;
            seekEpoch=dispatchEpoch=handledEpoch=doneEpoch=0;
            dispatchSamples=donePosition=frozenMs=0;
            exactLength=-1; seeking=false; outputPrimed=false; frozenProgress=null; seekCacheBytes=lastSeekMs=totalSeekMs=0; seekCacheCount=cancelledSeeks=0; actualBufferFrames=actualBufferCapacityFrames=0;
        }
        midiSeekDisplay = null;                                                                 
        stateVersion++;
        Thread t = new Thread(new Runnable() {
            public void run() { session(p, restart); }
        }, "m65play");
        thread = t;
        t.start();
    }

                                                                                                 
    private int readPcm(long pos, short[] out, int n) {
        if (pos < listStart || pos >= rendered) return 0;
        int got = 0;
        long base = listStart;
        for (short[] c : chunks) {
            if (pos < base + c.length) {
                int off = (int) (pos - base);
                int k = Math.min(c.length - off, n - got);
                System.arraycopy(c, off, out, got, k);
                got += k; pos += k;
                if (got == n) break;
            }
            base += c.length;
        }
        return got;
    }

                                                              
    private void prune(long limit) {
        while (!chunks.isEmpty() && listStart + chunks.get(0).length <= limit) {
            listStart += chunks.get(0).length;
            chunks.remove(0);
        }
    }

                                                                                                              
    private Object hintSession;
    private Method hintReport;

    private void startHint(long targetNs) {
        try {
            if (android.os.Build.VERSION.SDK_INT < 31) return;
            Object mgr = act.getSystemService("performance_hint");
            if (mgr == null) return;
            Method create = mgr.getClass().getMethod("createHintSession", int[].class, long.class);
            Object s = create.invoke(mgr, new int[]{android.os.Process.myTid()}, targetNs);
            if (s == null) return;
            hintReport = s.getClass().getMethod("reportActualWorkDuration", long.class);
            hintSession = s;
            boosted = true;
        } catch (Throwable e) { hintSession = null; }
    }

    private void reportHint(long ns) {
        Object s = hintSession;
        if (s == null || ns <= 0) return;
        try { hintReport.invoke(s, ns); } catch (Throwable e) { hintSession = null; }
    }

    private void closeHint() {
        Object s = hintSession;
        hintSession = null;
        boosted = false;
        if (s == null) return;
        try { s.getClass().getMethod("close").invoke(s); } catch (Throwable e) { }
    }

    private boolean repeatWholeDspInput() {
                                                                             
                                                                            
                                                                       
        return midiOriginMs == 0 && act.repeatOne() && midiSourceBytes == null;
    }

                                                                                       
    private void renderLoop(byte[] file, int srate) {
        final long ahead = srate * (long) AHEAD_MS / 1000;
        final long gap = srate * (long) REPEAT_GAP_MS / 1000;
        startHint(CHUNK * 1000000000L / srate / 2);
        try {
            synchronized (lock) { reps.add(new long[]{0, -1}); lock.notifyAll(); }
            while (!stopFlag) {
                long epoch=0, target=0;
                synchronized (lock) {
                    while (!stopFlag && dispatchEpoch == handledEpoch &&
                            (seeking || renderDone || (rendered - writePos > ahead && !pcmMidiRenderMore()))) {
                        try { lock.wait(50); } catch (InterruptedException e) { return; }
                    }
                    if (stopFlag) break;
                    if (dispatchEpoch != handledEpoch) {
                        epoch=dispatchEpoch; target=dispatchSamples; handledEpoch=epoch;
                    }
                }
                if (epoch != 0) {
                    long pos; long begin=System.nanoTime();
                    synchronized (MainActivity.LOCK) {
                        pos=MainActivity.nSeekSamples(target,epoch);
                        seekCacheBytes=MainActivity.nSeekCacheBytes(); seekCacheCount=MainActivity.nSeekCacheCount();
                    }
                    synchronized (lock) {
                        if (!stopFlag && epoch==seekEpoch && pos>=0) {
                                                                                                       
                            if (pos<target) exactLength=pos;
                            chunks.clear(); reps.clear(); reps.add(new long[]{0,exactLength});
                            listStart=rendered=writePos=pos;
                            markHead=0; markPos=pos;
                            renderDone=false;
                        }
                        donePosition=pos; doneEpoch=epoch;
                        lastSeekMs=(System.nanoTime()-begin)/1000000;
                        lock.notifyAll();
                    }
                    continue;
                }
                short[] b = new short[CHUNK];
                long t0 = System.nanoTime();
                int n;
                synchronized (MainActivity.LOCK) {
                    n = MainActivity.nRender(b);
                    seekCacheBytes=MainActivity.nSeekCacheBytes(); seekCacheCount=MainActivity.nSeekCacheCount();
                }
                if(n<0) throw new IllegalStateException("DSP render "+n);
                long dt = System.nanoTime() - t0;
                reportHint(dt);
                if (n > 0 && dt > 0) {
                    float sp = (float) (n / (double) srate / (dt / 1e9));
                    speed = speed == 0 ? sp : speed * 0.95f + sp * 0.05f;
                }
                boolean end = n < CHUNK;
                synchronized (lock) {
                                                                                               
                                                                                          
                    if(seeking) continue;
                    if (n > 0) {
                        short[] c = b;
                        if (n < b.length) { c = new short[n]; System.arraycopy(b, 0, c, 0, n); }
                        chunks.add(c);
                        rendered += n;
                    }
                    if (end) {
                        long[] r = reps.get(reps.size() - 1);
                        exactLength=r[1]=rendered-r[0];
                        if(!repeatWholeDspInput()) renderDone=true;
                    }
                    lock.notifyAll();
                }
                if(end) {
                    stateVersion++;
                    act.runOnUiThread(new Runnable(){public void run(){act.updateService();}});
                }
                if (!end || renderDone) continue;
                                                                                               
                int r;
                synchronized (MainActivity.LOCK) { r = MainActivity.nLoadPlayback(file, act.hybridJit); }
                if (r != 0) throw new IllegalStateException("DSP repeat "+r);
                synchronized (lock) {
                    if(seeking) continue;
                    chunks.add(new short[(int) gap]);
                    rendered += gap;
                    reps.add(new long[]{rendered, exactLength});
                    lock.notifyAll();
                }
            }
        } catch(Throwable e) {
            error="DSP: "+e; synchronized(lock) { donePosition=-2; doneEpoch=dispatchEpoch; renderDone=true; lock.notifyAll(); }
        } finally {
            closeHint();
            synchronized (lock) { renderDone = true; lock.notifyAll(); }
        }
    }

    private AudioTrack createTrack(int srate, int bufBytes) {
        return createTrack(srate, bufBytes, 1);
    }

    private AudioTrack createTrack(int srate, int bufBytes, int channels) {
        int channelMask = channels == 2 ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
        AudioAttributes aa = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        AudioFormat af = new AudioFormat.Builder().setSampleRate(srate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(channelMask).build();
        AudioTrack t = null;
        try {
            t = new AudioTrack(aa, af, bufBytes, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
            if (t.getState() == AudioTrack.STATE_INITIALIZED) return t;
        } catch (RuntimeException ignored) { }
        if (t != null) t.release();
        t = new AudioTrack(AudioManager.STREAM_MUSIC, srate, channelMask,
                AudioFormat.ENCODING_PCM_16BIT, bufBytes, AudioTrack.MODE_STREAM);
        if (t.getState() == AudioTrack.STATE_INITIALIZED) return t;
        t.release();
        throw new IllegalStateException("AudioTrack initialization failed");
    }

    private AudioTrack createYamahaTrack() {
        return createYamahaTrack(YamahaPcmStream.RATE);
    }

    private AudioTrack createYamahaTrack(int srate) {
        int minBuf = AudioTrack.getMinBufferSize(srate, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) throw new IllegalStateException("AudioTrack stereo minimum buffer query failed: " + minBuf);
        synchronized (audioGate) {
            if (stopFlag) return null;
            trackChannels = 2;
            minimumBufferBytes = minBuf;
            int selectedBytes = audioBufferBytesForChannels(srate, minBuf, act.audioBufferMs, 2);
            int capacityBytes = audioBufferBytesForChannels(srate, minBuf, MAX_AUDIO_BUFFER_MS, 2);
            AudioTrack out = null;
            liveBufferResize = false;
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                try { out = createTrack(srate, capacityBytes, 2); } catch (RuntimeException ignored) { }
                if (out != null) {
                    liveBufferResize = resizeBuffer(out, act.audioBufferMs) > 0;
                    if (!liveBufferResize) { out.release(); out = null; }
                }
            }
            if (out == null) {
                out = createTrack(srate, selectedBytes, 2);
                actualBufferFrames = actualBufferCapacityFrames = selectedBytes / 4;
                try {
                    actualBufferFrames = out.getBufferSizeInFrames();
                    actualBufferCapacityFrames = out.getBufferCapacityInFrames();
                } catch (Throwable ignored) { }
                if (actualBufferFrames <= 0) actualBufferFrames = selectedBytes / 4;
                if (actualBufferCapacityFrames <= 0) actualBufferCapacityFrames = selectedBytes / 4;
            }
            track = out;
            updateOutputGain();
            return out;
        }
    }

    private final class YamahaAudioSink {
        final AudioTrack output;
        final int sampleRate;
        long bytesSubmitted, musicBytesSubmitted;
        final boolean nonBlockingWrites;
        YamahaAudioSink(AudioTrack output) { this(output, YamahaPcmStream.RATE, false); }
        YamahaAudioSink(AudioTrack output, int sampleRate, boolean nonBlockingWrites) {
            this.output = output;
            this.sampleRate = sampleRate;
            this.nonBlockingWrites = nonBlockingWrites;
        }

        boolean write(byte[] pcm, boolean music) throws java.io.IOException {
            int off = 0;
            while (off < pcm.length && !stopFlag) {
                if (!waitUntilUnpaused()) return false;
                int n;
                synchronized (audioGate) {
                    if (stopFlag) return false;
                    n = nonBlockingWrites
                            ? output.write(pcm, off, pcm.length - off, AudioTrack.WRITE_NON_BLOCKING)
                            : output.write(pcm, off, pcm.length - off);
                }
                if (n < 0) throw new java.io.IOException("AudioTrack stereo write returned " + n);
                if (n == 0) {
                    try { Thread.sleep(5); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
                    continue;
                }
                off += n;
                bytesSubmitted += n;
                if (music) musicBytesSubmitted += n;
                yamahaFramesWritten = musicBytesSubmitted / 4;
                if (!outputPrimed && bytesSubmitted / 4 >= primeFrames(sampleRate)) {
                    outputPrimed = true;
                    playIfAllowed(output);
                }
            }
            return off == pcm.length;
        }

        boolean silence(long frames) throws java.io.IOException {
            byte[] zero = new byte[4096];
            long bytesLeft = frames * 4;
            while (bytesLeft > 0 && !stopFlag) {
                int n = (int) Math.min(zero.length, bytesLeft);
                n &= ~3;
                if (n == 0) break;
                if (!write(n == zero.length ? zero : java.util.Arrays.copyOf(zero, n), false)) return false;
                bytesLeft -= n;
            }
            return bytesLeft == 0;
        }

        boolean drain() throws java.io.IOException {
                                                                      
            final long musicEnd = bytesSubmitted / 4;
            final long pad = Math.max(sampleRate * (long) YAMAHA_DRAIN_PAD_MS / 1000,
                    Math.max(0, actualBufferFrames - musicEnd));
            if (!silence(pad)) return false;
            if (!outputPrimed) {
                outputPrimed = true;
                playIfAllowed(output);
            }
                                                                            
                                                                               
            final long target = musicEnd + sampleRate * (long) YAMAHA_DRAIN_MARGIN_MS / 1000;
            long lastHead = output.getPlaybackHeadPosition() & 0xFFFFFFFFL;
            long deadline = System.nanoTime() + 3000000000L;
            if (yamahaProfile != null) yamahaProfile.mark("AudioTrack drain begin music_end=" + musicEnd
                    + " target=" + target + " submitted=" + bytesSubmitted / 4 + " head=" + lastHead
                    + " buffer_frames=" + actualBufferFrames);
            while (!stopFlag && lastHead < target) {
                boolean wasPaused = paused;
                if (!waitUntilUnpaused()) return false;
                if (wasPaused) deadline = System.nanoTime() + 3000000000L;
                long nowHead = output.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                if (nowHead > lastHead) {
                    lastHead = nowHead;
                    deadline = System.nanoTime() + 3000000000L;
                } else if (System.nanoTime() >= deadline && !paused) {
                    if (lastHead >= musicEnd) {
                        if (yamahaProfile != null) yamahaProfile.mark("AudioTrack drain padding-only stall head=" + lastHead
                                + " music_end=" + musicEnd + " submitted=" + bytesSubmitted / 4);
                        break;
                    }
                    throw new java.io.IOException("AudioTrack drain stalled at frame " + lastHead
                            + " music_end=" + musicEnd + " target=" + target
                            + " submitted=" + bytesSubmitted / 4 + " state=" + output.getState()
                            + " underruns=" + output.getUnderrunCount());
                }
                if (lastHead < target) {
                    try { Thread.sleep(10); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
                }
            }
            if (!stopFlag && yamahaProfile != null) yamahaProfile.mark("AudioTrack drain complete head=" + lastHead
                    + " music_end=" + musicEnd + " submitted=" + bytesSubmitted / 4);
            return !stopFlag;
        }
    }

    private static void recordMa7Failure(YamahaStartupProfile profile, Throwable failure) {
        if (profile == null) return;
        for (int level=0; failure != null && level<5; ++level, failure=failure.getCause()) {
            String[] lines=failure.toString().split("\\r?\\n");
            for (int i=0;i<lines.length&&i<28;++i) profile.mark("MA-7 startup: " + lines[i]);
        }
    }

    private static String compactYamahaFailure(Throwable failure) {
        String text = failure.toString();
        int end = text.indexOf(": YAMAHA_STAGE=");
        if (end < 0) end = text.indexOf('\n');
        String headline = end < 0 ? text : text.substring(0, end);
        return headline.substring(0, Math.min(300, headline.length()))
                + (text.length() <= 450 ? "" : "\nLast stderr: " + text.substring(text.length() - 450));
    }

    private YamahaWorkerProcess startYamahaWorker(byte[] file, YamahaRuntimeCommand command, boolean midi) throws java.io.IOException {
        final YamahaStartupProfile profile = yamahaProfile;
        if (profile != null) profile.mark("launch BOX64_DYNAREC=" + command.environment.get("BOX64_DYNAREC"));
        YamahaWorkerProcess worker = YamahaWorkerProcess.startProfiled(command.argv, command.environment,
                file, command.workingDirectory, midi, profile == null ? null : profile::mark);
        if (profile != null) profile.mark("process started");
        return worker;
    }

    private static final java.util.regex.Pattern TERMINAL_MMF_REFUSAL =
            java.util.regex.Pattern.compile("(?:MaSmw_Open selector=5 result=-20|Load\\([^\\r\\n]*\\)=-20)(?![0-9])");
    private static final class TerminalMmfRetry extends java.io.IOException {
        final byte[] input;
        TerminalMmfRetry(byte[] input) { this.input=input; }
    }
    static byte[] terminalMmfRetry(byte[] input,Throwable failure) {
        for(int i=0;failure!=null && i<6;++i,failure=failure.getCause()) {
            String message=failure.getMessage();
            if(message!=null && TERMINAL_MMF_REFUSAL.matcher(message).find())
                return YamahaPlaybackDuration.neutralizeTerminalZeroGate(input);
        }
        return null;
    }

    private boolean yamahaRepeatSameRoute(boolean midi,boolean ma7) {
        return act.repeatOne() && (!midi || midiOriginMs==0)
                && MidiEngineChoice.sameYamahaRoute(midi,ma7,act.midiEngineChoice,act.mmfMa7);
    }

    private boolean playYamaha(byte[] mmfd, YamahaRuntimeCommand command, int blocks,
                               AudioTrack output, boolean midi, boolean ma7) throws Exception {
        if (ma7) return playMa7(mmfd, output, midi);
        if (output == null) return false;
        YamahaAudioSink sink = new YamahaAudioSink(output);
        int repetitions = 0;
        boolean triedTerminalMmf = false;
        YamahaRuntimeCommand selected = command;
        final YamahaWarmPool pool = ma7 ? ma7Pool : warmPool;
        while (!stopFlag) {
            sink.musicBytesSubmitted = 0;
            yamahaFramesWritten = 0;
            setYamahaStage("starting worker");
            YamahaWorkerProcess worker = null;
            YamahaWarmWorker.Session warm = null;
            try {
                YamahaPcmStream pcm = null;
                {
                    YamahaWarmWorker ready = null;
                    try {
                        setYamahaStage("acquiring unified Yamaha worker");
                        mmfTiming("worker.acquire.begin");
                        ready = pool.acquire(() -> stopFlag);
                        mmfTiming(ready != null ? "worker.acquire.ready" : "worker.acquire.no_warm");
                        if (stopFlag) return false;
                        if (ready != null) {
                            warmStarting = ready;
                            try {
                                if (stopFlag) return false;
                                final YamahaStartupProfile profile = yamahaProfile;
                                setYamahaStage(midi?"warm MIDI request":"warm MMF request");
                                mmfTiming("worker.open.begin");
                                warm = !midi && durationMs <= 0
                                        ? ready.beginAdaptiveMmf(mmfd, blocks, profile == null ? null : profile::mark)
                                        : ready.begin(mmfd, blocks, midi, profile == null ? null : profile::mark);
                                mmfTiming("worker.open.header");
                                setYamahaStage(midi?"warm MIDI header ready":"warm MMF header ready");
                            } finally { warmStarting = null; }
                        }
                    } catch (java.io.IOException failure) {
                        if (stopFlag) return false;
                        if (!midi && !triedTerminalMmf) {
                            byte[] retry = terminalMmfRetry(mmfd,failure);
                            if (retry != null) throw new TerminalMmfRetry(retry);
                        }
                                                                                 
                                                                                 
                                                                                  
                                                                                   
                        if (ma7) {
                            recordMa7Failure(yamahaProfile,failure);
                            throw new java.io.IOException("MA-7 worker failed: " + compactYamahaFailure(failure), failure);
                        }
                        if (ready == null) pool.disable();
                        if (yamahaProfile != null) yamahaProfile.mark("warm fallback: " + compactYamahaFailure(failure));
                    }
                }
                if (warm == null) {
                    if (stopFlag) return false;
                    if (ma7) throw new java.io.IOException("MA-7 worker not ready");
                    mmfTiming("worker.cold.begin");
                    setYamahaStage("starting one-shot worker");
                    worker = startYamahaWorker(mmfd, selected, midi);
                    yamahaProcess = worker;
                    setYamahaStage("waiting for Yamaha PCM header");
                    try {
                    pcm = worker.openPcm();
                } catch (java.io.IOException first) {
                    if (stopFlag) return false;
                    if (!midi && !triedTerminalMmf) {
                        byte[] retry = terminalMmfRetry(mmfd,first);
                        if (retry != null) throw new TerminalMmfRetry(retry);
                    }
                    if (selected != command || "0".equals(selected.environment.get("BOX64_DYNAREC"))) {
                        throw new java.io.IOException("Interpreter startup failed: " + compactYamahaFailure(first)
                                , first);
                    }
                    if (yamahaProfile != null) yamahaProfile.mark("dynarec failed: " + compactYamahaFailure(first));
                    worker.close();
                    if (stopFlag) return false;
                    selected = command.interpreterDiagnostic();
                    setYamahaStage("retry Box64 interpreter (no PCM yet)");
                    try {
                        worker = startYamahaWorker(mmfd, selected, midi);
                        yamahaProcess = worker;
                        if (stopFlag) return false;
                        pcm = worker.openPcm(45000);
                        AppDiagnostics.i("SGMP-Yamaha", "interpreter retry returned valid PCM header");
                    } catch (java.io.IOException second) {
                        if (stopFlag) return false;
                        if (!midi && !triedTerminalMmf) {
                            byte[] retry = terminalMmfRetry(mmfd,second);
                            if (retry != null) throw new TerminalMmfRetry(retry);
                        }
                        throw new java.io.IOException("Both Box64 modes failed before PCM.\n"
                                + compactYamahaFailure(second), second);
                    }
                }
                }
                if (stopFlag) return false;
                if (!midi) {
                    int plannedMs = (warm != null ? warm.plannedBlocks : blocks) * 20;
                    if (durationMs <= 0) {
                        durationMs = plannedMs;
                        stateVersion++;
                        if (warm != null && warm.plannedBlocks != blocks) {
                                                                                           
                            blocks = warm.plannedBlocks;
                            if (!ma7) {
                                command = YamahaRuntimeCommand.createForMmf(act.getFilesDir(), blocks);
                                selected = command;
                            }
                        }
                    }
                    if (yamahaProfile != null) yamahaProfile.mark("published_mmf_ms=" + plannedMs);
                }
                setYamahaStage("valid YPCM header; receiving Yamaha PCM");
                long blockFrames = 0;
                java.security.MessageDigest pcmHash = AppDiagnostics.ENABLED ? java.security.MessageDigest.getInstance("SHA-256") : null;
                byte[] block;
                while (!stopFlag) {
                    if (!waitUntilUnpaused()) break;
                    block = warm != null ? warm.readBlock() : pcm.readBlock();
                    if (block == null) break;
                    if (blockFrames == 0) {
                        mmfTiming("pcm.first");
                        setYamahaStage("first PCM block received");
                        AppDiagnostics.i("SGMP-Yamaha", "stage=first-pcm-block bytes=" + block.length);
                    }
                    blockFrames += block.length / 4;
                    if (pcmHash != null) pcmHash.update(block);
                    if (!sink.write(block, true)) break;
                    if (preparing) {
                        preparePct = (int) Math.min(99, 100 * sink.musicBytesSubmitted
                                / (Math.max(1L, YamahaPcmStream.RATE * 4L / 3)));
                        if (sink.musicBytesSubmitted >= YamahaPcmStream.RATE * 4L / 3) {
                            preparing = false;
                            stateVersion++;
                        }
                    }
                    if (blockFrames == block.length / 4)
                        setYamahaStage("first PCM block accepted by AudioTrack");
                }
                if (stopFlag) return false;
                if (warm != null) {

                    if (!warm.ended()) throw new java.io.IOException("warm Yamaha missing ready marker");
                    setYamahaStage("warm worker returned to idle");
                } else {
                    if (!pcm.ended()) throw new java.io.IOException("Yamaha Worker stopped before YPCM end marker");
                    setYamahaStage("waiting for worker exit");
                    worker.finish();
                }
                setYamahaStage("Yamaha PCM complete");
                if (pcmHash != null && yamahaProfile != null) {
                    StringBuilder hex = new StringBuilder(64);
                    for (byte value : pcmHash.digest()) { hex.append(Character.forDigit((value >>> 4) & 15, 16)); hex.append(Character.forDigit(value & 15, 16)); }
                    yamahaProfile.mark((midi ? "midi_pcm_sha256=" : "mmf_pcm_sha256=") + hex + " mode=" + (warm != null ? "warm" : "one-shot"));
                }
                yamahaExactFrames = blockFrames;
                preparing = false;
                stateVersion++;
                long pcmMs = (blockFrames * 1000L + YamahaPcmStream.RATE - 1) / YamahaPcmStream.RATE;
                if (yamahaProfile != null) yamahaProfile.mark("pcm_ms=" + pcmMs + " nominal_ms=" + durationMs);
                if (!midi && pcmMs != durationMs)
                    AppDiagnostics.i("SGMP-Yamaha", "MMF PCM differs from planned duration: " + pcmMs + "/" + durationMs);
            } catch (TerminalMmfRetry retry) {
                triedTerminalMmf = true;
                mmfd = retry.input;
                selected = command;
                continue;
            } finally {
                if (warm != null) warm.close();
                if (yamahaProcess == worker) yamahaProcess = null;
                if (worker != null) worker.close();
                pool.replenish();
            }
            final long musicEnd = sink.bytesSubmitted / 4;
            if (!sink.drain()) return false;
            if (!yamahaRepeatSameRoute(midi,false)) return true;
                                                                             
            long gapLeft = Math.max(0, YamahaPcmStream.RATE * (long) REPEAT_GAP_MS / 1000
                    - (sink.bytesSubmitted / 4 - musicEnd));
            if (!sink.silence(gapLeft)) return false;
            if (!yamahaRepeatSameRoute(midi,false)) return true;
            yamahaRepStartFrames = sink.bytesSubmitted / 4;
            yamahaFramesWritten = 0;
            yamahaExactFrames = -1;
            repetitions++;
            if (repetitions == Integer.MAX_VALUE) repetitions = 0;
        }
        return false;
    }

                                                                   
    private boolean playMa7(byte[] mmfd, AudioTrack output, boolean midi) throws Exception {
        if (output == null) return false;
        final int sampleRate = 48000;
                                                                              
                                                                       
        final YamahaAudioSink sink = new YamahaAudioSink(output, sampleRate, !midi);
        boolean triedTerminalMmf = false;
        while (!stopFlag) {
            final long uiBase = sink.bytesSubmitted / 4;
            ma7MmfUiOnset = -1;
            ma7MmfUiBase = uiBase;
            sink.musicBytesSubmitted = 0;
            yamahaFramesWritten = 0;
            Ma7WarmWorkerProcess worker = null;
            Ma7WarmWorkerProcess.Session session = null;
            long blockFrames = 0;
            try {
                setYamahaStage("acquiring isolated warm MA-7 Worker");
                mmfTiming("worker.acquire.begin");
                worker = ma7PersistentPool.acquire(() -> stopFlag);
                mmfTiming(worker != null ? "worker.acquire.ready" : "worker.acquire.no_warm");
                if (stopFlag || worker == null) return false;
                ma7WarmPlayback = worker;
                setYamahaStage(midi?"opening MIDI in persistent MA-7":"opening MMF in persistent MA-7");
                try {
                    mmfTiming("worker.open.begin");
                    session = worker.begin(mmfd,midi);
                    mmfTiming("worker.open.header");
                } catch(java.io.IOException failure) {
                    if(stopFlag)return false;
                    byte[] retry = midi || triedTerminalMmf ? null : terminalMmfRetry(mmfd,failure);
                    if(retry==null)throw failure;
                    triedTerminalMmf=true;
                    mmfd=retry;
                    continue;
                }
                ReferenceDuration ref=referenceDuration;
                if(ref!=null&&!stopFlag){
                    if(session.durationMs>0&&session.durationMs<=Ma7ReferenceDurationWorker.MAX_MS)ref.accept(session.durationMs);
                    else {
                        int fallback=midi?javaMidiFallback(mmfd):0;
                        if(midi&&fallback>0)yamahaMidiMusicMs=fallback;
                        ref.fail(fallback);
                    }
                    stateVersion++;
                }
                if (session.durationMs > 0 && session.durationMs <= Ma7ReferenceDurationWorker.MAX_MS && !stopFlag && (midi || ma7MmfUiDurationMs == 0)) {
                    durationMs = session.durationMs;
                    if (midi) yamahaMidiMusicMs = session.durationMs;
                    stateVersion++;
                    if (yamahaProfile != null)
                        yamahaProfile.mark("ma7_yamaha_reported_duration_ms=" + durationMs);
                }
                YamahaPcmStream pcm = session.pcm;
                setYamahaStage("MA-7 persistent 48 kHz PCM stream active");
                java.security.MessageDigest pcmHash = AppDiagnostics.ENABLED ? java.security.MessageDigest.getInstance("SHA-256") : null;
                byte[] block;
                int lastPcmLeft = 0, lastPcmRight = 0;
                while (true) {
                    if (stopFlag) worker.requestStop();
                    else if (!waitUntilUnpaused()) continue;
                    block = pcm.readBlock();
                    if (block == null) break;
                    if (blockFrames == 0) mmfTiming("pcm.first");
                    if (!midi && !stopFlag && ma7MmfUiOnset < 0) {
                        int first = Ma7MmfUiClock.firstSignalFrame(block);
                        if (first >= 0) {
                            long onset = blockFrames + first;
                            if (ma7MmfUiDurationMs == 0)
                                ma7MmfUiDurationMs = Ma7MmfUiClock.audibleDurationMs(session.durationMs, onset);
                            ma7MmfUiOnset = uiBase + onset;
                        }
                    }
                    blockFrames += block.length / 4;
                    if (pcmHash != null) pcmHash.update(block);
                    if (AppDiagnostics.ENABLED && block.length >= 4) {
                        int end = block.length - 4;
                        lastPcmLeft = (short) ((block[end] & 255) | ((block[end+1] & 255) << 8));
                        lastPcmRight = (short) ((block[end+2] & 255) | ((block[end+3] & 255) << 8));
                    }
                    if (!stopFlag && !sink.write(block, true)) worker.requestStop();
                    if (preparing && !stopFlag) {
                        preparePct = (int) Math.min(99, 100 * sink.musicBytesSubmitted
                                / Math.max(1L, sampleRate * 4L / 3));
                        if (sink.musicBytesSubmitted >= sampleRate * 4L / 3) {
                            preparing = false;
                            stateVersion++;
                        }
                    }
                }
                if (!pcm.ended()) throw new java.io.IOException("MA-7 Worker stopped before YPCM end marker");
                                                                           
                                                                           
                                                                                
                                                                          
                yamahaExactFrames = blockFrames;
                yamahaFramesWritten = sink.musicBytesSubmitted / 4;
                long pcmMs = (blockFrames * 1000L + sampleRate - 1) / sampleRate;
                if (!stopFlag) {
                    if (!midi && ma7MmfUiDurationMs == 0 && ma7MmfUiOnset >= uiBase)
                        ma7MmfUiDurationMs = Ma7MmfUiClock.audibleDurationMs((int)Math.min(Integer.MAX_VALUE, pcmMs), ma7MmfUiOnset - uiBase);
                    if (durationMs <= 0) durationMs = (int) Math.min(Integer.MAX_VALUE, pcmMs);
                    preparing = false;
                    stateVersion++;
                }
                if (yamahaProfile != null) yamahaProfile.mark(
                        "MA-7 PCM complete pcm_ms=" + pcmMs + " yamaha_ms=" + session.durationMs
                        + " delta_ms=" + (pcmMs - session.durationMs)
                        + " frames=" + blockFrames + " submitted=" + sink.musicBytesSubmitted / 4
                        + " final_pcm_left=" + lastPcmLeft + " final_pcm_right=" + lastPcmRight);
                mmfTiming("natural.pcm_eos");
                setYamahaStage("MA-7 PCM EOS received; draining Android audio");
                if (!sink.drain()) return false;
                mmfTiming("natural.android_drained");
                if (stopFlag) return false;
                setYamahaStage("MA-7 audio drained; checking next RDY7");
                boolean guestClosedCleanly = false;
                try {
                    mmfTiming("natural.ready_wait.begin");
                    session.finish();
                    guestClosedCleanly = true;
                    mmfTiming("natural.ready_wait.ok");
                } catch (java.io.IOException workerCleanupFailure) {
                    mmfTiming("natural.ready_wait.failed");
                    String reason=workerCleanupFailure.getMessage();
                    int nl=reason==null?-1:reason.indexOf('\n');
                    if(nl>=0) reason=reason.substring(0,nl);
                    if(reason!=null && reason.length()>160) reason=reason.substring(0,160);
                    Throwable cause=workerCleanupFailure.getCause();
                    if (AppDiagnostics.ENABLED) AppDiagnostics.i("SGMP-MMF-TIME","MA7_DIAG152 stage=recycle id="+mmfTimingId
                            +" reason="+reason+" cause="+(cause==null?"none":cause.getClass().getSimpleName()));
                                                                                
                                                                                  
                                                                                 
                    if (yamahaProfile != null) yamahaProfile.mark(
                            "MA-7 guest cleanup failed AFTER COMPLETE PCM AUDIO: "
                            + compactYamahaFailure(workerCleanupFailure));
                    worker.close();
                    setYamahaStage("MA-7 played completely; warm guest restarting");
                }
                if (pcmHash != null && yamahaProfile != null) {
                    StringBuilder hex = new StringBuilder(64);
                    for (byte value : pcmHash.digest()) {
                        hex.append(Character.forDigit((value >>> 4) & 15, 16));
                        hex.append(Character.forDigit(value & 15, 16));
                    }
                    yamahaProfile.mark("ma7_warm_pcm_sha256=" + hex + " rate=48000 frames=" + blockFrames
                            + " duration_ms=" + pcmMs + " close="
                            + (guestClosedCleanly ? "successful_RDY7" : "recycled_after_PCM_EOS"));
                }
            } finally {
                                                                         
                                                                              
                                                                            
                                                                            
                if (worker != null && session != null && stopFlag
                        && !session.ended() && session.pcm.ended()) {
                    long started = android.os.SystemClock.elapsedRealtime();
                    try {
                        mmfTiming("stop.ma7.eos");
                        session.finishAfterManualStop();
                        mmfTiming("stop.ma7.ready");
                        if (yamahaProfile != null) yamahaProfile.mark(
                                "MA-7 MANUAL_STOP reused_RDY7 elapsed_ms="
                                + (android.os.SystemClock.elapsedRealtime() - started));
                    } catch (java.io.IOException stopCleanupFailure) {
                        worker.close();
                        if (yamahaProfile != null) yamahaProfile.mark(
                                "MA-7 MANUAL_STOP recycled_guest: "
                                + compactYamahaFailure(stopCleanupFailure));
                    }
                }
                if (ma7WarmPlayback == worker) ma7WarmPlayback = null;
                if (worker != null && (session == null || !session.ended())) worker.close();
                ma7PersistentPool.replenish();
            }
            if (stopFlag) return false;
            setYamahaStage("MA-7 PCM complete; next Worker warmed if needed");
            final long musicEnd = uiBase + sink.musicBytesSubmitted / 4;
            if (!yamahaRepeatSameRoute(midi,true)) return true;
            long gapLeft = Math.max(0, sampleRate * (long) REPEAT_GAP_MS / 1000
                    - (sink.bytesSubmitted / 4 - musicEnd));
            if (!sink.silence(gapLeft)) return false;
            if (!yamahaRepeatSameRoute(midi,true)) return true;
            yamahaRepStartFrames = sink.bytesSubmitted / 4;
            yamahaFramesWritten = 0;
            yamahaExactFrames = -1;
        }
        return false;
    }

    private void session(String p, MidiRestart restart) {
        AudioTrack tr = null;
        Thread renderer = null;
        boolean finishedNormally = false;
        boolean useYamaha = false;
        boolean useMa7 = false;
        final int fileFormat = TrackScanner.format(name);
        try {
            final int midiEngine=act.midiEngineChoice;
            final boolean midi=fileFormat==TrackScanner.MIDI && MidiEngineChoice.usesYamaha(midiEngine);
            final boolean ma7=MidiEngineChoice.routeMa7(midi,fileFormat==TrackScanner.MMF,midiEngine,act.mmfMa7);
            useMa7 = ma7;
            if(restart!=null&&restart.pcm!=null) {
                useYamaha=true;
                useMa7=restart.pcm.rate==48000;
                yamahaMode=true;wav=true;rate=restart.pcm.rate;activeYamahaMidiCaptureRate=rate;
                midiSourceBytes=restart.original;
                if(!stopFlag)midiPlanning.prime(restart.original);
                readMidiVibration(restart.original);
                durationMs=restart.originalDuration;
                yamahaMidiMusicMs=restart.originalDuration;
                setYamahaStage("playing complete original MIDI capture");
                tr=createYamahaTrack(rate);
                if(tr==null||stopFlag)return;
                finishedNormally=playPreparedYamahaMidi(tr,restart.pcm,restart.requestedMs);
                return;
            }
            ma7MmfUiFromSound = ma7 && fileFormat == TrackScanner.MMF;
            mmfTimingId = fileFormat == TrackScanner.MMF ? android.os.SystemClock.elapsedRealtimeNanos() : 0L;
            if (midi || fileFormat == TrackScanner.MMF) {
                useYamaha = true;
                yamahaProfile = new YamahaStartupProfile(act, midi ? "MIDI" : (ma7 ? "MMF_MA7" : "MMF"), act.audioBufferMs);
                setYamahaStage(midi ? "reading SMF" : "reading MMF");
                if(AppDiagnostics.ENABLED && ma7) AppDiagnostics.i("SGMP-MMF-TIME","MA7_DIAG153 track id="+mmfTimingId
                        +" file="+name.replace('\n',' ').replace('\r',' '));
                mmfTiming("file.read.begin");
                final byte[] original = restart == null
                        ? (midi ? readMidiForPlayback(p) : act.readTrack(p))
                        : restart.original;
                final byte[] midiInput = midi && restart != null
                        ? (restart.slice.dspOnly
                            ? MidiSeekSlice.at(original,restart.requestedMs).bytes
                            : restart.slice.bytes)
                        : original;
                if (midi) {
                    midiSourceBytes = original;
                    if (!stopFlag) midiPlanning.prime(original);
                }
                mmfTiming("file.read.end");
                setYamahaStage("input read name=" + name + " bytes=" + original.length);
                yamahaMode = true;
                wav = true;                                                      
                rate = ma7 ? 48000 : YamahaPcmStream.RATE;
                if(midi)activeYamahaMidiCaptureRate=rate;
                                                                                      
                if (midi) readMidiVibration(original);
                final MmfCommandTail.Plan commandTail = midi || YamahaPlaybackDuration.hasOldTailRule(original)
                        ? null : MmfCommandTail.analyze(original);
                final byte[] candidate = commandTail == null ? original : commandTail.bytes;
                if(midi)measureMidiDisplay(original);
                else if(!ma7)requestReferenceDuration(referenceDuration,candidate,false);
                final YamahaPlaybackDuration.PlaybackInput mmf = midi ? null : (ma7 ? YamahaPlaybackDuration.forMa7(candidate) : (commandTail == null ? YamahaPlaybackDuration.forMa5Playback(original) : YamahaPlaybackDuration.forMa5CommandTail(commandTail)));
                final YamahaPlaybackDuration.MidiInput smf = midi ? (ma7 ? YamahaPlaybackDuration.forMa7Midi(midiInput) : YamahaPlaybackDuration.forMidi(midiInput)) : null;
                final byte[] file = midi ? smf.bytes : ma7
                        ? YamahaPlaybackDuration.prepareTerminalMmfForMa7(mmf)
                        : YamahaPlaybackDuration.prepareTerminalMmfForMa5(candidate,mmf);
                if (midi) {
                    
                    if (smf!=null) midiRepairFlags|=smf.repairFlags;
                }
                if (ma7 && !midi && file != mmf.bytes) mmfTiming("mmf.compat.before_open");
                if (midi) {
                    if(ma7) {
                                                                                 
                                                                              
                        yamahaMidiMusicMs=-1;
                    } else {
                        yamahaMidiMusicMs=smf.musicMs;
                        if(file!=original)setYamahaStage("MIDI compatibility applied (memory only)");
                    }
                }
                int blocks = midi ? (ma7?1:(yamahaMidiMusicMs + 2019) / 20) : mmf.blocks;
                if (!midi) {
                                                                            
                                                                             
                    if (mmf.omittedSamples && mmf.correctedCrc) mmfNotice = "ATR+CRC";
                    else if (mmf.omittedSamples) mmfNotice = "ATR!";
                    else if (mmf.correctedCrc) mmfNotice = "CRC!";
                    if (mmf.omittedSamples)
                        setYamahaStage("MMF empty ATR removed before worker startup (memory only)");
                    if (mmf.correctedCrc)
                        setYamahaStage("MMF CRC corrected before worker startup (memory only)");
                }
                if (ma7 && !midi && file.length == original.length - 2
                        && (original[original.length - 2] & 255) == 0x1d
                        && (original[original.length - 1] & 255) == 0x0f) {
                    setYamahaStage("MA-7 discarded verified padding outside the SMAF root (memory only)");
                }
                setYamahaStage("duration parsed");
                if (!midi) {
                    try { smafEffects = SmafEffects.parse(mmf.bytes); }
                    catch (java.io.IOException e) { AppDiagnostics.i("SGMP-Yamaha", "SMAF effects unavailable: " + e); }
                }
                durationMs = midi ? yamahaMidiMusicMs : commandTail == null ? 0 : commandTail.durationMs;
                if(commandTail != null) {
                    if(ma7) ma7MmfUiDurationMs=commandTail.durationMs;
                    mmfTiming("mmf.command_tail.before_open");
                }
                if (yamahaProfile != null) yamahaProfile.mark("planned_upper_blocks=" + blocks);
                preparing = true;
                preparePct = 0;
                stateVersion++;
                setYamahaStage("installing private runtime");
                YamahaRuntimeInstaller.ensureInstalled(act);
                setYamahaStage("runtime installed");
                if (midi && !ma7) {
                    setYamahaStage("checking MIDI worker");
                    YamahaRuntimeInstaller.ensureMidiWorker(act);
                    setYamahaStage("MIDI worker checked");
                }
                                                                                 
                                                                              
                                                                                  
                YamahaRuntimeCommand command = ma7 ? null
                        : (midi ? YamahaRuntimeCommand.createForMidi(act.getFilesDir())
                        : YamahaRuntimeCommand.createForMmf(act.getFilesDir(), blocks));
                setYamahaStage("creating stereo AudioTrack");
                tr = createYamahaTrack(rate);
                if (tr == null || stopFlag) return;
                setYamahaStage("AudioTrack created");
                finishedNormally = playYamaha(file, command, blocks, tr, midi, ma7);
                return;
            }
            final byte[] originalDsp = restart == null
                    ? (fileFormat == TrackScanner.MIDI ? readMidiForPlayback(p) : act.readTrack(p))
                    : restart.original;
            final byte[] file = restart == null ? originalDsp : restart.slice.bytes;
            if (fileFormat == TrackScanner.MIDI) {
                midiSourceBytes = originalDsp;
                if (!stopFlag) midiPlanning.prime(originalDsp,true);
                measureMidiDisplay(originalDsp);
            }
            final byte[] candidateDsp = fileFormat==TrackScanner.MIDI
                    ? (restart == null ? DspMidiInput.prepare(file)
                    : YamahaPlaybackDuration.teakLiteMidiPlaybackBytes(file)) : file;
            act.ensureInit();
            int r;
            final byte[] dspFile;
            synchronized (MainActivity.LOCK) {
                r = MainActivity.nLoadPlayback(candidateDsp, act.hybridJit);
                if (r != 0 && candidateDsp != file) {
                    r = MainActivity.nLoadPlayback(file, act.hybridJit);
                    dspFile = file;
                } else dspFile = candidateDsp;
                rate = MainActivity.nRate();
                durationMs = MainActivity.nDurationMs();
                AppDiagnostics.i("SGPM-R53", "load requested=" + (act.hybridJit ? "Hybrid" : "Interpreter") + " active=" + MainActivity.nHybridActive() + " hits=" + MainActivity.nJitHits());
            }
            if (r == -10 || r == -11 || r == -12) { error = "Формат не поддерживается"; return; }
            if (r != 0) { error = "Не удалось открыть (" + r + ")"; return; }
            if (fileFormat == TrackScanner.MIDI) readMidiVibration(originalDsp);
            wav = (file.length > 4 && file[0] == 'R' && file[1] == 'I' && file[2] == 'F' && file[3] == 'F')
                    || (file.length > 5 && file[0] == '#' && file[1] == '!' && file[2] == 'A' && file[3] == 'M' && file[4] == 'R');
            final int srate = rate;

            renderer = new Thread(new Runnable() {
                public void run() {
                    try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO); } catch (Throwable e) { }
                    renderLoop(dspFile, srate);
                }
            }, "m65dsp");
            renderer.setPriority(Thread.MAX_PRIORITY);
            renderer.start();

                                                                     
            final long startNeed = srate * (long) START_MS / 1000;
            synchronized (lock) {
                while (!stopFlag && !renderDone && rendered < startNeed) {
                    preparePct = (int) Math.min(99, 100 * rendered / startNeed);
                    try { lock.wait(20); } catch (InterruptedException e) { break; }
                }
            }
            if (stopFlag) return;


            int minBuf = AudioTrack.getMinBufferSize(srate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            synchronized (audioGate) {
                if (stopFlag) return;
                minimumBufferBytes = Math.max(0, minBuf);
                int requestedBufferMs = normalizeBufferMs(act.audioBufferMs);
                int selectedBytes = audioBufferBytes(srate, minBuf, requestedBufferMs);
                int capacityBytes = audioBufferBytes(srate, minBuf, MAX_AUDIO_BUFFER_MS);
                liveBufferResize = false;
                                                                                               
                                                                                                    
                if (android.os.Build.VERSION.SDK_INT >= 24) {
                    try { tr = createTrack(srate, capacityBytes); } catch (RuntimeException ignored) { }
                    if (tr != null) {
                        liveBufferResize = resizeBuffer(tr, requestedBufferMs) > 0;
                        if (!liveBufferResize) { tr.release(); tr = null; }
                    }
                }
                if (tr == null) {
                    tr = createTrack(srate, selectedBytes);
                    actualBufferFrames = actualBufferCapacityFrames = selectedBytes / 2;
                    try {
                        actualBufferFrames = tr.getBufferSizeInFrames();
                        actualBufferCapacityFrames = tr.getBufferCapacityInFrames();
                    } catch (Throwable ignored) { }
                    if (actualBufferFrames <= 0) actualBufferFrames = selectedBytes / 2;
                    if (actualBufferCapacityFrames <= 0) actualBufferCapacityFrames = selectedBytes / 2;
                }
                track = tr;
                updateOutputGain();
            }
                                                                                    
                                                                                       
            preparing = false;
            stateVersion++;
            try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO); } catch (Throwable e) { }

            short[] buf = new short[CHUNK];
            long written = 0;                                                                    
            boolean started = false;
            final boolean keepMidiPcm=fileFormat==TrackScanner.MIDI;
            while (!stopFlag) {
                if (!waitDspWriter()) break;
                if(error!=null) throw new IllegalStateException(error);
                if (pcmMidiReady() && applyPcmMidiJump(tr)) {
                    written=0; started=false;
                    continue;
                }
                if(paused && !seeking) continue;
                                                                                               
                                                                                            
                if (seeking) {
                    synchronized (audioGate) { outputPrimed=false; tr.pause(); tr.flush(); }
                    synchronized (lock) {
                        long epoch=seekEpoch;
                        long target=seekReqMs*srate/1000L;
                        if(exactLength>=0) target=Math.min(target,exactLength);
                        dispatchSamples=target; dispatchEpoch=epoch;
                        lock.notifyAll();
                        while(!stopFlag && error==null && epoch==seekEpoch && doneEpoch!=epoch) {
                            try { lock.wait(20); } catch (InterruptedException e) { return; }
                        }
                        if(stopFlag) break;
                        if(epoch!=seekEpoch) continue;
                        if(error!=null || donePosition<0) throw new IllegalStateException("DSP seek "+donePosition);
                        markHead=headPos();                                                       
                        markPos=donePosition;
                        totalSeekMs=(System.nanoTime()-seekStartedNs)/1000000;
                        seekReqMs=-1; seeking=false; frozenProgress=null;
                        lock.notifyAll();
                    }
                    written=0; started=false; stateVersion++;
                    act.runOnUiThread(new Runnable(){public void run(){act.updateService();}});
                    continue;
                }
                int n;
                synchronized (lock) {
                    long[] rp = repAt(writePos);
                    boolean atEnd=rp!=null && rp[1]>=0 && writePos>=rp[0]+rp[1] && !repeatWholeDspInput();
                    long avail = rendered - writePos;
                    if(atEnd || (avail<=0 && renderDone)) n=-1;
                    else if (avail <= 0) {
                        try { lock.wait(20); } catch (InterruptedException e) { break; }
                        continue;
                    } else {
                        long limit=Math.min(buf.length,avail);
                        if(rp!=null && rp[1]>=0 && !repeatWholeDspInput()) limit=Math.min(limit,rp[0]+rp[1]-writePos);
                        n = readPcm(writePos, buf, (int)limit);
                                                                                     
                        long floor=keepMidiPcm?DspMidiPcmSeek.pruneBefore(writePos,srate):writePos;
                        PcmMidiJump jump=pcmMidiJump;
                        prune(jump==null?floor:Math.min(floor,jump.frame));
                        long[] heard=repAt(playAbs());
                        while(reps.size()>1 && reps.get(0)!=heard && reps.get(1)[0]<=playAbs()) reps.remove(0);
                    }
                }
                if(n<0) {
                                                                                                
                    if(!waitDspWriter()) return;
                    if(seeking || pcmMidiReady()) continue;
                    if(!started) { outputPrimed=true; playIfAllowed(tr); started=true; }
                                                                                        
                                                                                        
                                                                              
                    short[] z=new short[CHUNK]; long padded=0;
                    long end=System.currentTimeMillis()+3000;
                    while(!stopFlag && !seeking && !pcmMidiReady() && (tr.getPlaybackHeadPosition()&0xFFFFFFFFL)<written) {
                        if(paused) { if(!waitDspWriter()) return; end=System.currentTimeMillis()+3000; }
                        if(pcmMidiReady() || System.currentTimeMillis()>=end) break;
                        synchronized (audioGate) {
                            long need=(long)actualBufferFrames-written-padded;
                            if (need>0 && !paused && !stopFlag && !seeking && !pcmMidiReady()) {
                                int w=tr.write(z,0,(int)Math.min(z.length,need),AudioTrack.WRITE_NON_BLOCKING);
                                if(w<0) throw new IllegalStateException("AudioTrack.write " + w);
                                if(w>0) padded+=w;
                            }
                        }
                        try {Thread.sleep(20);} catch(InterruptedException e){return;}
                    }
                    if(!waitDspWriter()) return;
                    if(seeking || pcmMidiReady()) continue;
                    synchronized(lock) {
                        if(seeking || pcmMidiReady()) continue;
                        finishedNormally=true;
                                                                                                      
                        active=false;
                    }
                    break;
                }
                if (n <= 0) continue;
                int off = 0;
                while (off < n && !stopFlag && !seeking && !pcmMidiReady()) {
                    if (!waitDspWriter()) break;
                    if(seeking || pcmMidiReady()) break;
                    int w;
                    synchronized (audioGate) {
                        if (paused || seeking || stopFlag || pcmMidiReady()) continue;
                        if (!started && written + off >= primeFrames(srate)) {
                            outputPrimed=true; playIfAllowed(tr); started=true;
                        }
                        w = tr.write(buf, off, n - off, AudioTrack.WRITE_NON_BLOCKING);
                        if (w < 0) throw new IllegalStateException("AudioTrack.write " + w);
                        if (w > 0) off += w;
                        if (!started && written + off >= primeFrames(srate)) {
                            outputPrimed=true; playIfAllowed(tr); started=true;
                        }
                    }
                    if (w == 0) { try { Thread.sleep(10); } catch (InterruptedException e) { break; } }
                }
                synchronized (lock) { writePos += off; lock.notifyAll(); }
                written += off;
                try { underruns = tr.getUnderrunCount(); } catch (Throwable e) { }
            }
        } catch (Throwable e) {
            StringBuilder where = new StringBuilder();
            StackTraceElement[] st = e.getStackTrace();
            for (int i = 0; st != null && i < st.length && i < 6; i++)
                where.append("\n").append(st[i].getClassName().replaceAll(".*\\.", "")).append('.')
                        .append(st[i].getMethodName()).append(':').append(st[i].getLineNumber());
            if (useYamaha && yamahaProfile != null) yamahaProfile.mark("error: " + compactYamahaFailure(e));
            if (!stopFlag) {
                if (useYamaha) {
                    YamahaWorkerProcess worker = yamahaProcess;
                    String diagnostics = worker != null ? worker.diagnosticText() : "";
                    error = (useMa7 ? "Yamaha MA-7 [" : "Yamaha MA-5 [") + yamahaStage + "]: " + e
                            + (diagnostics.isEmpty() ? "" : "\n" + diagnostics) + where;
                } else error = "Ошибка (v" + act.installedVersionName() + "): " + e + where;
            }
        } finally {
            disposeMidiPcm(restart);
            boolean wasStop = stopFlag;
            ReferenceDuration ref=referenceDuration;
            if(ref!=null)ref.cancel();
            YamahaStartupProfile profile = yamahaProfile;
            if (profile != null) {
                profile.mark("result=" + (wasStop ? "stopped" : finishedNormally ? "complete" : "failed"));
                profile.publish();
                yamahaProfile = null;
            }
            stopFlag = true;
            synchronized (lock) { lock.notifyAll(); }
            if (renderer != null) { try { renderer.join(); } catch (InterruptedException e) { } }
            if (!useYamaha && fileFormat==TrackScanner.MIDI) synchronized(lock) {
                pcmMidiJump=null;
                chunks.clear();
                listStart=rendered;
            }
            if (!useYamaha) synchronized (MainActivity.LOCK) {
                AppDiagnostics.i("SGPM-R53", "close active=" + MainActivity.nHybridActive() + " cumulative_hits=" + MainActivity.nJitHits());
                MainActivity.nClosePlayback();
            }
            seeking=false; seekReqMs=-1; outputPrimed=false;
            synchronized (audioGate) {
                track = null;
                liveBufferResize = false;
                trackChannels = 1;
                if (tr != null) {
                    if (wasStop) mmfTiming("stop.release.begin");
                    try { tr.pause(); tr.flush(); } catch (Throwable e) { }
                    tr.release();
                    if (wasStop) mmfTiming("stop.release.end");
                }
            }
            yamahaMode = false;
            smafEffects = SmafEffects.EMPTY;
            midiVibration = MidiVibration.EMPTY;
            if (!useYamaha) yamahaStage = "idle";
            preparing = false;
            stateVersion++;
            if (!wasStop) {
                active = false;
                final boolean completed = finishedNormally;
                final Thread completedThread = Thread.currentThread();
                act.runOnUiThread(new Runnable() {
                    public void run() {
                        if (thread != completedThread) return;                                              
                        boolean advance = completed && !paused && act.audioFocus.hasFocus();
                        act.releaseAudioFocus();
                        if (advance && MidiEngineChoice.freshRepeat(fileFormat==TrackScanner.MIDI,
                                fileFormat==TrackScanner.MMF,act.repeatOne())) start(p);
                        else if (advance) act.trackFinished();
                        act.updateService();
                    }
                });
            }
        }
    }
}
