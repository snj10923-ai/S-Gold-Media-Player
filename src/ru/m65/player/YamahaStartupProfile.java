package ru.m65.player.r53beta;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

                                                                                                
final class YamahaStartupProfile {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    static final String NAME = "SGMP-Yamaha-profile.txt";
    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(32), r -> { Thread t = new Thread(r, "yamaha-profile-io"); t.setDaemon(true); return t; },
            new ThreadPoolExecutor.DiscardOldestPolicy());
    static { IO.allowCoreThreadTimeOut(true); }
    private final MainActivity act;
    private final long start = System.nanoTime();
    private final long id = System.currentTimeMillis();
    private final StringBuilder pending = new StringBuilder();
    private boolean started;
    YamahaStartupProfile(MainActivity act, String format, int bufferMs) {
        this.act = act;
        mark("session version=" + act.installedVersionName() + " format=" + format + " buffer_ms=" + bufferMs);
    }
    synchronized void mark(String event) {
        if (!AppDiagnostics.ENABLED) return;
        if (pending.length() >= 24000) return;
        String s = event.replace('\r',' ').replace('\n',' ');
        if (s.length() > 350) s = s.substring(0,350);
        pending.append(id).append(" +").append((System.nanoTime()-start)/1000000L).append(" ms ").append(s).append('\n');
    }
    synchronized void audioStarted() {
        if (!AppDiagnostics.ENABLED) return;
        if (started) return;
        started = true;
        mark("AudioTrack.play returned (not acoustic onset)");
        publish();
    }
    synchronized void publish() {
        if (!AppDiagnostics.ENABLED) return;
        if (pending.length()==0) return;
        final byte[] data = pending.toString().getBytes(StandardCharsets.UTF_8);
        pending.setLength(0);
        IO.execute(() -> {
            try {
                File f = new File(act.getFilesDir(), NAME);
                appendBounded(f,data);
                YamahaDiagnosticExport.publishProfile(act,f);
            } catch (Exception e) { AppDiagnostics.i("SGMP-Yamaha", "profile save failed: " + e); }
        });
    }
    static void appendBounded(File f, byte[] data) throws java.io.IOException {
        if(data.length > MAX_BYTES) throw new java.io.IOException("profile entry too large");
        boolean append = f.length() <= MAX_BYTES - data.length;
        try (FileOutputStream out = new FileOutputStream(f, append)) {
            if (!append) out.write("--- profile rotated ---\n".getBytes(StandardCharsets.UTF_8));
                                                                           
            if (data.length + (!append ? 24 : 0) <= MAX_BYTES) out.write(data);
        }
    }
}
