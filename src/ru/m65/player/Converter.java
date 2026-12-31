package ru.m65.player.r53beta;

import android.media.MediaScannerConnection;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

   
                                                                                 
                                                                        
                                                                  
                                                                              
   
class Converter {
    final MainActivity act;
    volatile boolean running = false;
    volatile boolean cancel = false;
    volatile String status = null;                                            
    volatile String result = null;                                

    Converter(MainActivity a) { act = a; }

    String where = "Music/S-Gold Media Player";

    File outDir() {
        File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "S-Gold Media Player");
        d.mkdirs();
        if (d.isDirectory()) { where = "Music/S-Gold Media Player"; return d; }
                                                                                                              
        File a = act.getExternalFilesDir(Environment.DIRECTORY_MUSIC);
        if (a != null) { a.mkdirs(); where = "Android/data/ru.m65.player.r53beta/files/Music"; return a; }
        return d;
    }

    void start(final List<String> tracks) {
        if (running || tracks.isEmpty()) return;
        running = true;
        cancel = false;
        status = "Подготовка…";
        act.playback.stop();
        act.updateService();
        final List<String> list = new ArrayList<String>(tracks);
        final int midiEngine = act.midiEngineChoice;
        final boolean mmfMa7 = act.mmfMa7;
        new Thread(new Runnable() {
            public void run() {
                int ok = 0;
                String err = null;
                File dir = null;
                try {
                    if (!act.playback.awaitExportIdle(() -> cancel)) throw new java.io.InterruptedIOException("cancelled");
                    dir = outDir();
                    for (int i = 0; i < list.size() && !cancel; i++) {
                        String t = list.get(i);
                        String nm = MainActivity.displayName(t);
                        String pre = list.size() > 1 ? (i + 1) + "/" + list.size() + " " : "";
                        status = pre + nm;
                        String e = convertOne(t, nm, dir, pre, midiEngine, mmfMa7);
                        if (e == null) ok++; else err = nm + ": " + e;
                    }
                } catch (Throwable e) {
                    err = e.getClass().getSimpleName() + ": " + e.getMessage();
                }
                status = null;
                running = false;
                if (cancel) result = "Отменено";
                else if (err != null && ok == 0) result = "Не получилось\n" + err;
                else result = "Готово: " + ok + " MP3\nв " + where + (err == null ? "" : "\nОшибка: " + err);
            }
        }, "m65mp3").start();
    }

                                                                                                                
    private File save(File tmp, File dir, String base) {
        for (int k = 1; k < 100; k++) {
            File out = new File(dir, k == 1 ? base + ".mp3" : base + " (" + k + ").mp3");
            try { if (!out.createNewFile()) continue; }
            catch (java.io.IOException e) { return null; }
            try (java.io.FileInputStream in = new java.io.FileInputStream(tmp);
                 FileOutputStream o = new FileOutputStream(out)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                return out;
            } catch (Throwable e) {
                out.delete();
                return null;
            }
        }
        return null;
    }

    private String convertYamaha(byte[] file, String nm, File dir, String pre, boolean midi, boolean ma7) throws Exception {
        File tmp = File.createTempFile("yamaha-export-", ".mp3", act.getCacheDir());
        try {
            YamahaMp3Export.render(act, file, tmp, midi, ma7, () -> cancel,
                    percent -> status = pre + nm + "\n" + percent + "%");
            if (cancel) return "отменено";
            String base = nm.substring(0, nm.lastIndexOf('.'));
            File out = save(tmp, dir, base);
            if (out == null) {
                File own = act.getExternalFilesDir(Environment.DIRECTORY_MUSIC);
                if (own != null) { own.mkdirs(); out = save(tmp, own, base); if(out != null) where = "Android/data/ru.m65.player.r53beta/files/Music"; }
            }
            if (out == null) return "не удалось сохранить файл";
            try { MediaScannerConnection.scanFile(act, new String[]{out.getAbsolutePath()}, null, null); } catch (Throwable ignored) { }
            return null;
        } catch (Exception e) {
            if (cancel) return "отменено";
            return (ma7 ? "MA-7 MP3: " : "MA-5 MP3: ") + e.getMessage();
        } finally { tmp.delete(); }
    }

    private String convertOne(String path, String nm, File dir, String pre, int midiEngine, boolean mmfMa7) throws Exception {
        byte[] file = act.readTrack(path);
        String lower = nm.toLowerCase(java.util.Locale.ROOT);
        boolean midi = lower.endsWith(".mid") || lower.endsWith(".midi") || lower.endsWith(".kar") || lower.endsWith(".smf");
        boolean mmf = lower.endsWith(".mmf");
        if (mmf || (MidiEngineChoice.usesYamaha(midiEngine) && midi))
            return convertYamaha(file, nm, dir, pre, midi,
                    MidiEngineChoice.routeMa7(midi, mmf, midiEngine, mmfMa7));
        act.ensureInit();
        int r, rate, dur;
        synchronized (MainActivity.LOCK) {
            r = MainActivity.nLoad(file);
            rate = MainActivity.nRate();
            dur = MainActivity.nDurationMs();
        }
        if (r != 0) return "формат не поддерживается";
        String base = nm;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
                                                                                                  
                                                                                        
        File tmp = new File(act.getCacheDir(), "convert.mp3");
        boolean complete = false;
        try {
            if (!MainActivity.nMp3Begin(rate)) return "ошибка кодировщика";
            try (FileOutputStream fo = new FileOutputStream(tmp)) {
                short[] b = new short[3200];
                long total = 0, expect = Math.max(1, (long) dur * rate / 1000);
                while (!cancel) {
                    int n;
                    synchronized (MainActivity.LOCK) { n = MainActivity.nRender(b); }
                    if (n < 0 || n > b.length) return "ошибка DSP: " + n;
                    if (n > 0) {
                        MainActivity.nHeadsetOutput(b, n);
                        byte[] encoded = MainActivity.nMp3Encode(b, n);
                        if (encoded == null) return "ошибка кодировщика";
                        fo.write(encoded);
                    }
                    total += n;
                    status = pre + nm + "\n" + Math.min(99, total * 100 / expect) + "%";
                    if (n < b.length) break;
                }
                if (cancel) return "отменено";
                byte[] tail = MainActivity.nMp3End();
                if (tail == null) return "ошибка завершения MP3";
                fo.write(tail);
            }
            complete = true;
        } finally {
            MainActivity.nMp3Abort();
            if (!complete) tmp.delete();
        }
        if (cancel) { tmp.delete(); return "отменено"; }
        File out = save(tmp, dir, base);
        if (out == null) {
                                                                
            File own = act.getExternalFilesDir(Environment.DIRECTORY_MUSIC);
            if (own != null) { own.mkdirs(); out = save(tmp, own, base); if (out != null) where = "Android/data/ru.m65.player.r53beta/files/Music"; }
        }
        tmp.delete();
        if (out == null) return "не удалось сохранить файл";
        try { MediaScannerConnection.scanFile(act, new String[]{out.getAbsolutePath()}, null, null); } catch (Throwable e) { }
        return null;
    }
}
