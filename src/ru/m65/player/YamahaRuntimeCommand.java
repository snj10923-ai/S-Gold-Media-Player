package ru.m65.player.r53beta;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

                                                                                                    
final class YamahaRuntimeCommand {
    static final String WORKER_DOS_PATH = "C:\\atsma2\\atsma2_mmf_pcm_worker.exe";
    static final String MIDI_WORKER_NAME = "atsma2_smf_pcm_worker.exe";
    static final String MIDI_WORKER_DOS_PATH = "C:\\atsma2\\" + MIDI_WORKER_NAME;
    static final String WARM_WORKER_NAME = "atsma2_mmf_warm_worker.exe";
    static final int MAX_WORKER_BLOCKS = YamahaPlaybackDuration.MA5_PLAYBACK_MAX_BLOCKS;

    interface RemoteFactory { Process start(List<String> a, Map<String,String> e, String c, boolean merge) throws IOException; }
    static volatile RemoteFactory remoteFactory;
    static Process start(List<String> a, Map<String,String> e, String c, boolean merge) throws IOException {
        RemoteFactory factory=remoteFactory;
        return factory==null ? startLocal(a,e,c,merge) : factory.start(a,e,c,merge);
    }
    static Process startLocal(List<String> a, Map<String,String> e, String c, boolean merge) throws IOException {
        ProcessBuilder pb=new ProcessBuilder(a);
        if(c!=null)pb.directory(new File(c));
        if(e!=null){pb.environment().clear();pb.environment().putAll(e);}
        pb.redirectErrorStream(merge);
        return pb.start();
    }

    final List<String> argv;
    final Map<String, String> environment;
    final String workingDirectory;

    private YamahaRuntimeCommand(List<String> argv, Map<String, String> environment, String workingDirectory) {
        this.argv = Collections.unmodifiableList(argv);
        this.environment = Collections.unmodifiableMap(environment);
        this.workingDirectory = workingDirectory;
    }

                                                                               
    static YamahaRuntimeCommand createForMmf(File filesDir, int blocks) throws IOException {
        return create(filesDir, blocks, 0, 1);
    }

                                                                                                   
    static YamahaRuntimeCommand create(File filesDir, int blocks, int flags, int context) throws IOException {
        return createInternal(filesDir, blocks, flags, context, false);
    }

    static YamahaRuntimeCommand createForMidi(File filesDir) throws IOException {
        return createInternal(filesDir, 1, 0, 3, true);
    }

    private static YamahaRuntimeCommand createInternal(File filesDir, int blocks, int flags, int context, boolean midi) throws IOException {
        if (filesDir == null) throw new NullPointerException("filesDir");
        if (blocks < 1 || blocks > MAX_WORKER_BLOCKS) throw new IOException("invalid Yamaha block limit");
        if (flags < 0) throw new IOException("invalid Yamaha flags");
        if (context < 0 || context > 12) throw new IOException("invalid Yamaha context");
        File root = new File(new File(filesDir, "yamaha"), "rootfs").getAbsoluteFile();
        File loader = new File(root, "lib/ld-linux-aarch64.so.1");
        File box64 = new File(root, "usr/local/bin/box64");
        File wine = new File(root, "opt/wine/bin/wine");
        File prefix = new File(root, "home/xuser/.wine");
        File yamahaDir = new File(prefix, "drive_c/atsma2");
        File worker = new File(yamahaDir, midi ? MIDI_WORKER_NAME : "atsma2_mmf_pcm_worker.exe");
        File smw5 = new File(yamahaDir, "M5_EmuSmw5.dll");
        File hw = new File(yamahaDir, "M5_EmuHw.dll");
        File vma = new File(yamahaDir, "fm_temp.vma");
        File unixWine = new File(root, "opt/wine/lib/wine/x86_64-unix");
        File x86Lib = new File(root, "lib/x86_64-linux-gnu");
        File rootLib = new File(root, "lib");
        File usrLib = new File(root, "usr/lib");
        requireFile(new File(root, ".sgmp-yamaha-runtime.sha256"), "installed Yamaha runtime marker");
        requireFile(loader, "AArch64 glibc loader");
        requireFile(box64, "Box64");
        requireFile(wine, "Wine");
        requireFile(new File(root, "opt/wine/lib/wine/i386-windows/version.dll"), "Wine PE32 version.dll builtin");
        requireFile(new File(root, "opt/wine/lib/wine/x86_64-windows/version.dll"), "Wine PE32+ version.dll builtin");
        requireFile(new File(prefix, "system.reg"), "Wine prefix");
        requireFile(worker, "PE32 Yamaha worker");
        requireFile(smw5, "M5_EmuSmw5.dll");
        requireFile(hw, "M5_EmuHw.dll");
        requireFile(vma, "fm_temp.vma");
        requireDir(yamahaDir, "Yamaha worker directory");
        requireDir(unixWine, "Wine x86-64 Unix modules");
        requireDir(x86Lib, "x86-64 guest libraries");
        requireDir(new File(root, "tmp"), "private Wine server directory root");
        requireDir(new File(root, "tmp/.cache"), "private fontconfig cache directory");
        requireFile(new File(root, "fm_temp.vma"), "working-directory VMA copy");
        requireFile(new File(root, "etc/fonts/fonts.conf"), "private fontconfig configuration");

        List<String> argv = new ArrayList<String>();
        argv.add(loader.getPath());
        argv.add("--library-path");
        argv.add(rootLib.getPath() + File.pathSeparator + usrLib.getPath());
        argv.add(box64.getPath());
        argv.add(wine.getPath());
        argv.add(midi ? MIDI_WORKER_DOS_PATH : WORKER_DOS_PATH);
        if (!midi) argv.add(Integer.toString(blocks));
        argv.add(Integer.toString(flags));
        argv.add(Integer.toString(context));

        Map<String, String> env = new LinkedHashMap<String, String>();
        env.put("HOME", new File(root, "home/xuser").getPath());
        env.put("USER", "xuser");
        env.put("TMPDIR", new File(root, "tmp").getPath());
        env.put("XDG_CACHE_HOME", new File(root, "tmp/.cache").getPath());
        env.put("FONTCONFIG_FILE", new File(root, "etc/fonts/fonts.conf").getPath());
        env.put("FONTCONFIG_PATH", new File(root, "etc/fonts").getPath());
        env.put("PATH", new File(root, "opt/wine/bin").getPath() + File.pathSeparator
                + new File(root, "usr/local/bin").getPath() + File.pathSeparator
                + new File(root, "usr/bin").getPath());
        env.put("WINEPREFIX", prefix.getPath());
        env.put("WINEDEBUG", "-all");
                                                                                       
                                                                     
        File downloads = new File("/storage/emulated/0/Download");
        if (AppDiagnostics.ENABLED && remoteFactory==null && new File(downloads, "SGMP_WINE_TRACE_ON").isFile()) {
            env.put("WINEDEBUG", "-all,+file");
            env.put("SGMP_WINE_TRACE_PATH", new File(downloads, "SGMP_WINE_FILE_OPS.log").getAbsolutePath());
        }
        env.put("WINEDLLOVERRIDES", "explorer.exe=d");
        env.put("LD_LIBRARY_PATH", rootLib.getPath() + File.pathSeparator + usrLib.getPath());
        env.put("BOX64_LD_LIBRARY_PATH", unixWine.getPath() + File.pathSeparator + x86Lib.getPath());
        env.put("BOX64_NOBANNER", "1");
        env.put("BOX64_DYNAREC", "1");
        return new YamahaRuntimeCommand(argv, env, root.getPath());
    }

    static final String MA7_WORKER_NAME = "sgmp_ma7_selector5_worker.exe";
    static final String MA7_DURATION_NAME = "ma7_duration_probe.exe";
    static final String MA7_WARM_NAME = "sgmp_ma7_warm_worker.exe";

    static YamahaRuntimeCommand createMa7Warm(File filesDir) throws IOException {
        YamahaRuntimeCommand base = createForMmf(filesDir, 1);
        File root = new File(base.workingDirectory);
        File folder = new File(root, "home/xuser/.wine/drive_c/atsma7");
        requireFile(new File(folder, MA7_WORKER_NAME), "MA-7 MMF worker");
        requireFile(new File(folder, "M7_EmuSmw7.dll"), "MA-7 synth library");
        requireFile(new File(folder, "M7_EmuHw.dll"), "MA-7 hardware library");
        File alsa = new File(folder, "ma7-alsa.conf");
        requireFile(alsa, "private MA-7 null audio configuration");
                                                                                      
                                                                                    
        File isolated = new File(root, "home/xuser/.wine-ma7");
        requireFile(new File(isolated, "system.reg"), "isolated MA-7 Wine prefix");
        requireFile(new File(isolated, "drive_c/atsma7/" + MA7_WARM_NAME), "MA-7 warm worker");
        Map<String,String> env = new LinkedHashMap<>(base.environment);
        env.put("WINEPREFIX", isolated.getAbsolutePath());
        env.put("ALSA_CONFIG_PATH", new File(isolated, "drive_c/atsma7/ma7-alsa.conf").getAbsolutePath());
        List<String> argv = new ArrayList<>(base.argv.subList(0,5));
        argv.add("C:\\atsma7\\" + MA7_WORKER_NAME);
        return new YamahaRuntimeCommand(argv, env, base.workingDirectory);
    }

    static YamahaRuntimeCommand createMa7Persistent(File filesDir) throws IOException {
        YamahaRuntimeCommand base=createMa7Warm(filesDir);
        List<String> argv=new ArrayList<String>(base.argv);
        argv.set(argv.size()-1, "C:\\atsma7\\" + MA7_WARM_NAME);
        return new YamahaRuntimeCommand(argv,new LinkedHashMap<String,String>(base.environment),base.workingDirectory);
    }

    static YamahaRuntimeCommand createMa7Duration(File filesDir) throws IOException {
        YamahaRuntimeCommand base = createMa7Warm(filesDir);
        File folder = new File(base.workingDirectory,"home/xuser/.wine/drive_c/atsma7");
        requireFile(new File(folder,MA7_DURATION_NAME),"MA-7 metadata probe");
        List<String> argv = new ArrayList<String>(base.argv);
        argv.set(argv.size()-1,"C:\\atsma7\\"+MA7_DURATION_NAME);
        return new YamahaRuntimeCommand(argv,new LinkedHashMap<String,String>(base.environment),base.workingDirectory);
    }

    static YamahaRuntimeCommand createWarm(File filesDir) throws IOException {
        YamahaRuntimeCommand base = createForMmf(filesDir, 1);
        File executable = new File(base.workingDirectory, "home/xuser/.wine/drive_c/atsma2/" + WARM_WORKER_NAME);
        requireFile(executable, "warm MMF worker");
        List<String> argv = new ArrayList<String>(base.argv.subList(0, 5));
        argv.add("C:\\atsma2\\" + WARM_WORKER_NAME);
        return new YamahaRuntimeCommand(argv, new LinkedHashMap<String,String>(base.environment), base.workingDirectory);
    }

                                                                                                        
    YamahaRuntimeCommand tunedStartup() throws IOException { return tunedStartup(false); }
    YamahaRuntimeCommand tunedMa7Startup() throws IOException { return tunedStartup(true); }

    private YamahaRuntimeCommand tunedStartup(boolean ma7) throws IOException {
        Map<String,String> env = new LinkedHashMap<String,String>(environment);
        File cache = new File(new File(workingDirectory).getParentFile(),
                ma7 ? "box64-dynacache-ma7-v040" : "box64-dynacache-v040");
        if (remoteFactory==null && !cache.isDirectory() && !cache.mkdirs() && !cache.isDirectory())
            throw new IOException("cannot create private Box64 DynaCache directory");
        env.put("BOX64_DYNACACHE_FOLDER", cache.getAbsolutePath());
                                                                                       
        env.put("BOX64_DYNACACHE", cacheBytes(cache) >= 128L*1024*1024 ? "2" : "1");
        env.put("BOX64_DYNACACHE_MIN", "64");
                                                                                   
        env.put("WINEDLLOVERRIDES", "explorer.exe=d;winemenubuilder.exe=d;wevtsvc=d");
        return new YamahaRuntimeCommand(new ArrayList<String>(argv), env, workingDirectory);
    }

    private static long cacheBytes(File folder) {
        long n = 0;
        File[] entries = folder.listFiles();
        if (entries != null) for (File entry : entries) if (entry.isFile()) n += entry.length();
        return n;
    }

    String startupDescription() {
        String path = environment.get("BOX64_DYNACACHE_FOLDER");
        if (path == null) return "startup=baseline";
        File folder = new File(path);
        File[] entries = folder.listFiles();
        return "startup=tuned BOX64_DYNACACHE=" + environment.get("BOX64_DYNACACHE")
                + " cache_entries=" + (entries == null ? 0 : entries.length)
                + " cache_bytes=" + cacheBytes(folder)
                + " overrides=" + environment.get("WINEDLLOVERRIDES");
    }

                                                                                                
    YamahaRuntimeCommand interpreterDiagnostic() {
        Map<String, String> env = new LinkedHashMap<String, String>(environment);
        env.put("BOX64_DYNAREC", "0");
        env.put("WINEDEBUG", "-all");
        return new YamahaRuntimeCommand(new ArrayList<String>(argv), env, workingDirectory);
    }

    private static void requireFile(File file, String label) throws IOException {
        if (remoteFactory==null && !file.isFile()) throw new IOException("Yamaha runtime missing " + label + ": " + file.getPath());
    }

    private static void requireDir(File file, String label) throws IOException {
        if (remoteFactory==null && !file.isDirectory()) throw new IOException("Yamaha runtime missing " + label + ": " + file.getPath());
    }
}
