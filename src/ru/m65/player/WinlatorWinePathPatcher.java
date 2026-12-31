package ru.m65.player.r53beta;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

                                                                                   
final class WinlatorWinePathPatcher {
    private static final String PREFIX = "/data/data/com.winlator/files/rootfs";
    private static final String NLS_BUILD_PATH = "/root/wine-build/wine-install-wow64/share/wine/nls";
    private static final long MAX_FILE_BYTES = 64L * 1024 * 1024;

    private WinlatorWinePathPatcher() { }

    static void patchRoot(File root) throws IOException {
        patchFile(new File(root, "opt/wine/bin/wineserver"), map(
                PREFIX + "/tmp/.wine-%u", "../../../tmp/.wine-%u",
                NLS_BUILD_PATH, "../../../opt/wine/share/wine/nls",
                PREFIX + "/usr/local/share/wine/nls", "../../../opt/wine/share/wine/nls",
                PREFIX + "/usr/share/wine/nls", "../../../opt/wine/share/wine/nls"));
        patchFile(new File(root, "opt/wine/lib/wine/x86_64-unix/ntdll.so"), map(
                PREFIX + "/tmp/.wine-%u/server-%llx-%llx", "tmp/.wine-%u/server-%llx-%llx",
                PREFIX, "../../.."));
        patchFile(new File(root, "opt/wine/lib/wine/x86_64-unix/nsiproxy.so"), map(
                PREFIX + "/tmp/ifaddrs", "tmp/ifaddrs"));
    }

    static void verifyRoot(File root) throws IOException {
        verifyFile(new File(root, "opt/wine/bin/wineserver"), map(
                "../../../tmp/.wine-%u", "../../../tmp/.wine-%u",
                "../../../opt/wine/share/wine/nls", "../../../opt/wine/share/wine/nls"), 4);
        verifyFile(new File(root, "opt/wine/lib/wine/x86_64-unix/ntdll.so"), map(
                "tmp/.wine-%u/server-%llx-%llx", "tmp/.wine-%u/server-%llx-%llx",
                "../../..", "../../.."), 2);
        verifyFile(new File(root, "opt/wine/lib/wine/x86_64-unix/nsiproxy.so"), map(
                "tmp/ifaddrs", "tmp/ifaddrs"), 1);
    }

    private static Map<String, String> map(String... pairs) {
        Map<String, String> result = new LinkedHashMap<String, String>();
        for (int i = 0; i < pairs.length; i += 2) result.put(pairs[i], pairs[i + 1]);
        return result;
    }

    static void patchFile(File file, Map<String, String> replacements) throws IOException {
        byte[] bytes = readElf(file);
        List<String> sources = new ArrayList<String>(replacements.keySet());
        Collections.sort(sources, (a, b) -> Integer.compare(b.length(), a.length()));
        for (String source : sources) {
            byte[] oldBytes = nulTerminated(source), newBytes = nulTerminated(replacements.get(source));
            if (newBytes.length > oldBytes.length)
                throw new IOException("replacement Wine path is longer than bundled path: " + source);
            int count = 0;
            for (int at = indexOf(bytes, oldBytes, 0); at >= 0; at = indexOf(bytes, oldBytes, at + oldBytes.length)) {
                count++;
                if (count > 1) throw new IOException("duplicate Winlator Wine path in " + file.getName() + ": " + source);
                System.arraycopy(newBytes, 0, bytes, at, newBytes.length);
                for (int i = at + newBytes.length; i < at + oldBytes.length; i++) bytes[i] = 0;
            }
            if (count != 1) throw new IOException("expected Winlator Wine path is missing from " + file.getName() + ": " + source);
        }
        writePrivateCopy(file, bytes);
    }

    private static void verifyFile(File file, Map<String, String> expected, int totalStrings) throws IOException {
        byte[] bytes = readElf(file);
        int total = 0;
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            byte[] needle = nulTerminated(entry.getKey());
            int count = count(bytes, needle);
            if (count == 0) throw new IOException("relocated Wine path missing in " + file.getName() + ": " + entry.getKey());
            total += count;
        }
        if (total != totalStrings) throw new IOException("unexpected relocated path inventory in " + file.getName());
        for (String old : new String[]{PREFIX, NLS_BUILD_PATH})
            if (indexOf(bytes, nulTerminated(old), 0) >= 0)
                throw new IOException("Winlator absolute path remains in " + file.getName());
    }

    private static byte[] readElf(File file) throws IOException {
        if (!file.isFile() || file.length() < 64 || file.length() > MAX_FILE_BYTES)
            throw new IOException("missing or oversized Wine ELF: " + file.getPath());
        byte[] bytes = new byte[(int) file.length()];
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) { in.readFully(bytes); }
        if ((bytes[0] & 255) != 0x7f || bytes[1] != 'E' || bytes[2] != 'L' || bytes[3] != 'F'
                || bytes[4] != 2 || bytes[5] != 1 || (bytes[18] & 255) != 62 || (bytes[19] & 255) != 0)
            throw new IOException("Wine path patch target is not an x86-64 ELF: " + file.getPath());
        return bytes;
    }

    private static void writePrivateCopy(File file, byte[] bytes) throws IOException {
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            out.seek(0);
            out.write(bytes);
            if (out.length() != bytes.length) out.setLength(bytes.length);
            out.getFD().sync();
        }
    }

    private static byte[] nulTerminated(String value) {
        byte[] text = value.getBytes(StandardCharsets.UTF_8);
        byte[] result = new byte[text.length + 1];
        System.arraycopy(text, 0, result, 0, text.length);
        return result;
    }

    private static int count(byte[] bytes, byte[] needle) {
        int n = 0;
        for (int at = indexOf(bytes, needle, 0); at >= 0; at = indexOf(bytes, needle, at + needle.length)) n++;
        return n;
    }

    private static int indexOf(byte[] bytes, byte[] needle, int start) {
        outer: for (int i = start; i <= bytes.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) if (bytes[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }
}
