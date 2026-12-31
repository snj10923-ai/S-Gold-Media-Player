package ru.m65.player.r53beta;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

                                                                                                
final class YamahaRuntimeInstaller {
    static final String ARCHIVE_ASSET = "yamaha-runtime.tar.gz";
    static final String HASH_ASSET = "yamaha-runtime.sha256";
    static final String MARKER = ".sgmp-yamaha-runtime.sha256";
    private static final String EXPECTED_SMW5 = "d6f890ba045351810c032e469b09a4f9d2870494d8acc07da023abf0cec96a3a";
    private static final String EXPECTED_HW = "665c88dffb84e038298aa159eca36ff5e251a7e408095cc9aabc288a5e0c45ad";
    private static final Object INSTALL_LOCK = new Object();

    private YamahaRuntimeInstaller() { }

    static File ensureInstalled(Context context) throws IOException {
        if (context == null) throw new NullPointerException("context");
        if (YamahaRuntimeCommand.remoteFactory!=null) return new File(context.getFilesDir(), "yamaha/rootfs");
        synchronized (INSTALL_LOCK) {
            File runtimeHome = new File(context.getFilesDir(), "yamaha");
            File root = new File(runtimeHome, "rootfs");
            String expected = readExpectedHash(context);
            if (isComplete(root, expected)) return root;

            if (!runtimeHome.isDirectory() && !runtimeHome.mkdirs()) throw new IOException("cannot create private Yamaha runtime directory");
                                                                                      
                                                                                            
            File stage = createPrivateDirectory(runtimeHome, "rootfs.installing-");

            MessageDigest digest = sha256();
            try {
                InputStream asset;
                try { asset = context.getAssets().open(ARCHIVE_ASSET); }
                catch (IOException e) { throw new IOException("Player MA2 runtime bundle is not included in this build. Build with SGMP_YAMAHA_RUNTIME_ARCHIVE.", e); }
                try (DigestInputStream hashed = new DigestInputStream(new BufferedInputStream(asset, 64 * 1024), digest);
                     GZIPInputStream gzip = new GZIPInputStream(hashed, 64 * 1024)) {
                    YamahaRuntimeArchive.extract(gzip, stage, new YamahaRuntimeArchive.SymlinkCreator() {
                        @Override public void create(String target, File link) throws IOException {
                            try { Os.symlink(target, link.getAbsolutePath()); }
                            catch (ErrnoException e) { throw new IOException("cannot create runtime symlink " + link.getName(), e); }
                        }
                    }, new YamahaRuntimeArchive.SymlinkInspector() {
                        @Override public boolean isLink(File path) throws IOException {
                            try { return OsConstants.S_ISLNK(Os.lstat(path.getAbsolutePath()).st_mode); }
                            catch (ErrnoException e) {
                                if (e.errno == OsConstants.ENOENT) return false;
                                throw new IOException("cannot inspect runtime path " + path, e);
                            }
                        }
                    });
                    byte[] drain = new byte[64 * 1024];
                    while (gzip.read(drain) >= 0) { }
                }
                String actual = hex(digest.digest());
                if (!expected.equals(actual)) throw new IOException("Yamaha runtime archive SHA-256 mismatch");
                File stagedRoot = new File(stage, "rootfs");
                validateFiles(stagedRoot);
                WinlatorWinePathPatcher.patchRoot(stagedRoot);
                WinlatorWinePathPatcher.verifyRoot(stagedRoot);
                ElfInterpreterPatcher.relocateWinlatorBox64(
                        new File(stagedRoot, "usr/local/bin/box64"),
                        new File(root, "lib/ld-linux-aarch64.so.1"));
                validatePatchedBox64(stagedRoot, root);
                writeMarker(new File(stagedRoot, MARKER), expected);
                publishVerifiedRoot(runtimeHome, stagedRoot, root);
                return root;
            } finally {
                deleteTree(stage);
            }
        }
    }

    private static File createPrivateDirectory(File parent, String prefix) throws IOException {
        File dir = new File(parent, prefix + UUID.randomUUID().toString());
        if (!dir.mkdir()) throw new IOException("cannot create Yamaha runtime directory: " + dir.getName());
        return dir;
    }

                                                                                            
    static void publishVerifiedRoot(File runtimeHome, File stagedRoot, File root) throws IOException {
        File saved = null;
        if (root.exists()) {
            File backup = createPrivateDirectory(runtimeHome, "runtime-backup-");
            saved = new File(backup, "rootfs");
            if (!root.renameTo(saved)) {
                backup.delete();
                throw new IOException("cannot preserve the previous Yamaha runtime");
            }
        }
        if (stagedRoot.renameTo(root)) return;
        if (saved != null) {
            if (!saved.renameTo(root))
                throw new IOException("cannot publish Yamaha runtime; previous runtime retained in " + saved.getParentFile().getName());
            saved.getParentFile().delete();
        }
        throw new IOException("cannot publish verified Yamaha runtime");
    }

                                                                                               
    static void ensureMidiWorker(Context context) throws IOException {
        if (YamahaRuntimeCommand.remoteFactory!=null)return;
        ensureExtraWorker(context, YamahaRuntimeCommand.MIDI_WORKER_NAME);
    }
    static void ensureWarmWorker(Context context) throws IOException {
        if (YamahaRuntimeCommand.remoteFactory!=null)return;
        ensureExtraWorker(context, YamahaRuntimeCommand.WARM_WORKER_NAME);
    }
    static void ensureMa7Worker(Context context) throws IOException {
        if (YamahaRuntimeCommand.remoteFactory!=null)return;
        synchronized (INSTALL_LOCK) {
            File root = ensureInstalled(context);
            File folder = new File(root, "home/xuser/.wine/drive_c/atsma7");
            if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory())
                throw new IOException("cannot create MA-7 worker directory");
            installAsset(context, folder, "M7_EmuSmw7.dll", 12L*1024*1024,
                    "9e032c141a3dc281d96578f1a065640cc8b7f669fc52553140215f40f5745df4");
            installAsset(context, folder, "M7_EmuHw.dll", 4L*1024*1024,
                    "d1aec3bbc9bbb0ec78982ea7ea4ed8682f9a99de9eb7d48e5a1dc7ca47820165");
                                                                                         
                                                                                              
            for (String architecture : new String[]{"i386-windows", "x86_64-windows"}) {
                File wineModules = new File(root, "opt/wine/lib/wine/" + architecture);
                File systemModules = new File(root, "home/xuser/.wine/drive_c/windows/"
                        + ("i386-windows".equals(architecture) ? "syswow64" : "system32"));
                if (!wineModules.isDirectory() || !systemModules.isDirectory())
                    throw new IOException("missing MA-7 Wine module directory: " + architecture);
                for (String name : new String[]{"dsound.dll", "mmdevapi.dll", "winealsa.drv"}) {
                    String asset = "ma7-wine/" + architecture + "/" + name;
                    installMa7Asset(context, wineModules, name, asset, 2L*1024*1024, null);
                    installMa7Asset(context, systemModules, name, asset, 2L*1024*1024, null);
                }
            }
            File version = new File(root, "opt/wine/lib/wine/i386-windows/version.dll");
            File localVersion = new File(folder, "VERSION.dll");
            String versionSha = sha256File(version);
            if (!localVersion.isFile() || !versionSha.equals(sha256File(localVersion))) {
                File tmp = File.createTempFile("ma7-version-", ".part", folder);
                try {
                    try (InputStream in = new FileInputStream(version); FileOutputStream out = new FileOutputStream(tmp)) {
                        byte[] bytes = new byte[16384]; int n;
                        while ((n = in.read(bytes)) != -1) out.write(bytes, 0, n);
                    }
                    if (!versionSha.equals(sha256File(tmp)) || !tmp.renameTo(localVersion))
                        throw new IOException("cannot stage MA-7 local version.dll");
                } finally { tmp.delete(); }
            }
            installAsset(context, folder, "ma7-alsa.conf", 4096, null);
            installAsset(context, folder, YamahaRuntimeCommand.MA7_WORKER_NAME, 4L*1024*1024, null);
            installAsset(context, folder, YamahaRuntimeCommand.MA7_DURATION_NAME, 4L*1024*1024, null);
            installAsset(context, folder, YamahaRuntimeCommand.MA7_WARM_NAME, 4L*1024*1024, null);
            Ma7PrefixInstaller.ensure(root);
        }
    }

    private static void installAsset(Context context, File folder, String name, long maxSize,
                                     String expected) throws IOException {
        installMa7Asset(context, folder, name, name, maxSize, expected);
    }

    private static void installMa7Asset(Context context, File folder, String name, String asset,
                                       long maxSize, String expected) throws IOException {
        if (expected == null) {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(
                    context.getAssets().open(asset + ".sha256"), "US-ASCII"))) {
                expected = in.readLine();
            }
        }
        if (expected == null || !expected.matches("[0-9a-f]{64}"))
            throw new IOException("invalid MA-7 asset hash: " + name);
        File dst = new File(folder,name);
        if (dst.isFile() && expected.equals(sha256File(dst))) return;
        File tmp = File.createTempFile("ma7-", ".part", folder);
        try {
            try (InputStream in = context.getAssets().open(asset); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16384]; int n; long total = 0;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > maxSize) throw new IOException("oversized MA-7 asset: " + name);
                    out.write(buf, 0, n);
                }
            }
            if (!expected.equals(sha256File(tmp))) throw new IOException("MA-7 SHA-256 mismatch: " + name);
            if (!tmp.renameTo(dst)) throw new IOException("cannot install MA-7 asset: " + name);
        } finally { tmp.delete(); }
    }

    private static void ensureExtraWorker(Context context, String name) throws IOException {
        synchronized (INSTALL_LOCK) {
            File root = ensureInstalled(context);
            File dst = new File(root, "home/xuser/.wine/drive_c/atsma2/" + name);
            String expected;
            try (BufferedReader in = new BufferedReader(new InputStreamReader(context.getAssets().open(name + ".sha256"), "US-ASCII"))) {
                expected = in.readLine();
            }
            if (expected == null || !expected.matches("[0-9a-f]{64}")) throw new IOException("invalid MIDI worker hash");
            if (dst.isFile() && expected.equals(sha256File(dst))) return;
            File tmp = new File(dst.getParentFile(), name + ".part");
            try {
                try (InputStream in = context.getAssets().open(name); FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[16384]; int n; long total = 0;
                    while ((n = in.read(buf)) != -1) {
                        total += n; if (total > 4 * 1024 * 1024) throw new IOException("MIDI worker too large");
                        out.write(buf, 0, n);
                    }
                }
                if (!expected.equals(sha256File(tmp))) throw new IOException("MIDI worker SHA-256 mismatch");
                if (!tmp.renameTo(dst)) throw new IOException("cannot install MIDI worker");
            } finally { tmp.delete(); }
        }
    }

    private static String readExpectedHash(Context context) throws IOException {
        try (InputStream in = context.getAssets().open(HASH_ASSET);
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, "US-ASCII"))) {
            String line = reader.readLine();
            if (line == null) throw new IOException("Yamaha runtime hash asset is empty");
            String hash = line.trim().toLowerCase(Locale.US);
            if (hash.length() != 64) throw new IOException("invalid Yamaha runtime SHA-256 manifest");
            for (int i = 0; i < hash.length(); i++) if (Character.digit(hash.charAt(i), 16) < 0)
                throw new IOException("invalid Yamaha runtime SHA-256 manifest");
            return hash;
        }
    }

    private static boolean isComplete(File root, String expected) {
        try {
            File marker = new File(root, MARKER);
            if (!marker.isFile()) return false;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(marker), "US-ASCII"))) {
                if (!expected.equals(r.readLine())) return false;
            }
            validateFiles(root);
            WinlatorWinePathPatcher.verifyRoot(root);
            validatePatchedBox64(root, root);
            return true;
        } catch (IOException e) { return false; }
    }

    private static void validateFiles(File root) throws IOException {
        requireFile(root, "lib/ld-linux-aarch64.so.1");
        requireFile(root, "usr/local/bin/box64");
        requireFile(root, "opt/wine/bin/wine");
        requireFile(root, "opt/wine/lib/wine/i386-windows/version.dll");
        requireFile(root, "opt/wine/lib/wine/x86_64-windows/version.dll");
        requireFile(root, "home/xuser/.wine/system.reg");
        requireFile(root, "home/xuser/.wine/drive_c/atsma2/atsma2_mmf_pcm_worker.exe");
        requireFile(root, "home/xuser/.wine/drive_c/atsma2/M5_EmuSmw5.dll");
        requireFile(root, "home/xuser/.wine/drive_c/atsma2/M5_EmuHw.dll");
        requireFile(root, "home/xuser/.wine/drive_c/atsma2/fm_temp.vma");
        requireFile(root, "home/xuser/.wine/fm_temp.vma");
        requireFile(root, "fm_temp.vma");
        requireDir(root, "home/xuser/.wine/tmp");
        requireDir(root, "home/xuser/.wine/opt");
        requireDir(root, "opt/wine/lib/wine/x86_64-unix");
        requireDir(root, "lib/x86_64-linux-gnu");
        requireDir(root, "tmp");
        requireDir(root, "tmp/.cache");
        requireFile(root, "etc/fonts/fonts.conf");
        requireDir(root, "opt/wine/share/wine/nls");
        if (!EXPECTED_SMW5.equals(sha256File(new File(root, "home/xuser/.wine/drive_c/atsma2/M5_EmuSmw5.dll"))))
            throw new IOException("M5_EmuSmw5.dll hash mismatch; refusing to alter the original runtime");
        if (!EXPECTED_HW.equals(sha256File(new File(root, "home/xuser/.wine/drive_c/atsma2/M5_EmuHw.dll"))))
            throw new IOException("M5_EmuHw.dll hash mismatch; refusing to alter the original runtime");
    }

    private static void validatePatchedBox64(File root, File installedRoot) throws IOException {
        ElfInterpreterPatcher.verifyInterpreter(new File(root, "usr/local/bin/box64"),
                new File(installedRoot, "lib/ld-linux-aarch64.so.1").getAbsolutePath());
    }

    private static void requireFile(File root, String relative) throws IOException {
        if (!new File(root, relative).isFile()) throw new IOException("runtime bundle missing " + relative);
    }

    private static void requireDir(File root, String relative) throws IOException {
        if (!new File(root, relative).isDirectory()) throw new IOException("runtime bundle missing directory " + relative);
    }

    private static void writeMarker(File marker, String hash) throws IOException {
        try (FileOutputStream out = new FileOutputStream(marker)) { out.write((hash + "\n").getBytes("US-ASCII")); }
        marker.setReadable(true, false);
    }

    private static String sha256File(File file) throws IOException {
        MessageDigest d = sha256();
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) if (n > 0) d.update(buf, 0, n);
        }
        return hex(d.digest());
    }

    private static MessageDigest sha256() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException("SHA-256 is unavailable", e); }
    }

    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) s.append(String.format(Locale.US, "%02x", b & 0xff));
        return s.toString();
    }

    private static void deleteTree(File f) {
        try {
            try { Os.readlink(f.getAbsolutePath()); f.delete(); return; }
            catch (ErrnoException notLink) { }
            if (f.isDirectory()) {
                File[] children = f.listFiles();
                if (children != null) for (File child : children) deleteTree(child);
            }
            f.delete();
        } catch (RuntimeException ignored) { }
    }
}
