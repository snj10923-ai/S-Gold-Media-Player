package ru.m65.player.r53beta;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

                                                                                         
final class ElfInterpreterPatcher {
    static final String ORIGINAL_BOX64_SHA256 = "71ad0fa961366f41af340d0d89079fff682a2255181b74f10498b98bceb2e29d";
    static final String WINLATOR_INTERPRETER = "/data/data/com.winlator/files/rootfs/lib/ld-linux-aarch64.so.1";
    private static final long PT_INTERP = 3;
    private static final int ELF64_HEADER = 64;
    private static final int ELF64_PHDR = 56;
    private static final int MAX_INTERPRETER_BYTES = 4096;

    private ElfInterpreterPatcher() { }

    static void relocateWinlatorBox64(File box64, File appLoader) throws IOException {
        if (box64 == null || appLoader == null) throw new NullPointerException();
        String target = appLoader.getAbsolutePath();
        String current = readInterpreter(box64);
        if (target.equals(current)) return;
        String hash = sha256(box64);
        if (!ORIGINAL_BOX64_SHA256.equals(hash))
            throw new IOException("unrecognized Box64 binary hash; refusing to patch runtime executable");
        rewriteInterpreter(box64, WINLATOR_INTERPRETER, target);
        verifyInterpreter(box64, target);
    }

    static void verifyInterpreter(File elf, String expected) throws IOException {
        if (!expected.equals(readInterpreter(elf)))
            throw new IOException("ELF interpreter does not point to the app-private loader");
    }

                                                                 
    static void rewriteInterpreter(File elf, String expectedCurrent, String replacement) throws IOException {
        if (elf == null || expectedCurrent == null || replacement == null) throw new NullPointerException();
        byte[] replacementBytes = replacement.getBytes(StandardCharsets.UTF_8);
        if (replacement.length() == 0 || replacementBytes.length + 1 > MAX_INTERPRETER_BYTES
                || replacement.indexOf('\0') >= 0 || replacement.charAt(0) != '/')
            throw new IOException("invalid replacement ELF interpreter path");

        try (RandomAccessFile file = new RandomAccessFile(elf, "rw")) {
            long length = file.length();
            if (length < ELF64_HEADER) throw new IOException("truncated ELF header");
            byte[] header = new byte[ELF64_HEADER];
            file.seek(0);
            file.readFully(header);
            if ((header[0] & 0xff) != 0x7f || header[1] != 'E' || header[2] != 'L' || header[3] != 'F'
                    || header[4] != 2 || header[5] != 1 || header[6] != 1)
                throw new IOException("Box64 is not a little-endian ELF64 executable");
            if (u16(header, 18) != 183) throw new IOException("Box64 ELF machine is not AArch64");
            long phoff = u64(header, 32);
            int phentsize = u16(header, 54);
            int phnum = u16(header, 56);
            if (phentsize < ELF64_PHDR || phnum == 0 || phnum > 4096
                    || phoff < ELF64_HEADER || phoff > length
                    || (long) phentsize * phnum > length - phoff)
                throw new IOException("invalid ELF64 program header table");

            long interpHeader = -1;
            for (int i = 0; i < phnum; i++) {
                long at = phoff + (long) i * phentsize;
                file.seek(at);
                byte[] ph = new byte[ELF64_PHDR];
                file.readFully(ph);
                if (u32(ph, 0) == PT_INTERP) {
                    if (interpHeader >= 0) throw new IOException("ELF has multiple PT_INTERP segments");
                    interpHeader = at;
                }
            }
            if (interpHeader < 0) throw new IOException("ELF has no PT_INTERP segment");
            file.seek(interpHeader);
            byte[] ph = new byte[ELF64_PHDR];
            file.readFully(ph);
            long oldOffset = u64(ph, 8), oldSize = u64(ph, 32), oldMemSize = u64(ph, 40);
            if (oldOffset < 0 || oldSize < 2 || oldSize > MAX_INTERPRETER_BYTES || oldOffset > length
                    || oldSize > length - oldOffset || oldMemSize < oldSize)
                throw new IOException("invalid PT_INTERP bounds");
            byte[] oldBytes = new byte[(int) oldSize];
            file.seek(oldOffset);
            file.readFully(oldBytes);
            if (oldBytes[oldBytes.length - 1] != 0) throw new IOException("PT_INTERP is not NUL terminated");
            for (int i = 0; i < oldBytes.length - 1; i++)
                if (oldBytes[i] == 0) throw new IOException("PT_INTERP contains an embedded NUL");
            String old = new String(oldBytes, 0, oldBytes.length - 1, StandardCharsets.UTF_8);
            if (!expectedCurrent.equals(old)) throw new IOException("unexpected existing ELF interpreter: " + old);

            long newOffset = (length + 7L) & ~7L;
            if (newOffset < length || newOffset > Long.MAX_VALUE - replacementBytes.length - 1)
                throw new IOException("ELF interpreter offset overflow");
            file.seek(length);
            while (file.getFilePointer() < newOffset) file.write(0);
            file.write(replacementBytes);
            file.write(0);
            file.seek(interpHeader + 8);
            write64(file, newOffset);
            file.seek(interpHeader + 32);
            write64(file, replacementBytes.length + 1L);
            file.seek(interpHeader + 40);
            write64(file, replacementBytes.length + 1L);
            file.getFD().sync();
        }
    }

    static String readInterpreter(File elf) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(elf, "r")) {
            long length = file.length();
            if (length < ELF64_HEADER) throw new IOException("truncated ELF header");
            byte[] header = new byte[ELF64_HEADER];
            file.readFully(header);
            if ((header[0] & 0xff) != 0x7f || header[1] != 'E' || header[2] != 'L' || header[3] != 'F'
                    || header[4] != 2 || header[5] != 1 || header[6] != 1)
                throw new IOException("not a little-endian ELF64 executable");
            if (u16(header, 18) != 183) throw new IOException("ELF machine is not AArch64");
            long phoff = u64(header, 32);
            int phentsize = u16(header, 54), phnum = u16(header, 56);
            if (phentsize < ELF64_PHDR || phnum == 0 || phnum > 4096 || phoff < ELF64_HEADER
                    || phoff > length || (long) phentsize * phnum > length - phoff)
                throw new IOException("invalid ELF64 program header table");
            long interpOffset = -1, interpSize = -1;
            for (int i = 0; i < phnum; i++) {
                file.seek(phoff + (long) i * phentsize);
                byte[] ph = new byte[ELF64_PHDR];
                file.readFully(ph);
                if (u32(ph, 0) == PT_INTERP) {
                    if (interpOffset >= 0) throw new IOException("ELF has multiple PT_INTERP segments");
                    interpOffset = u64(ph, 8);
                    interpSize = u64(ph, 32);
                }
            }
            if (interpOffset < 0 || interpSize < 2 || interpSize > MAX_INTERPRETER_BYTES
                    || interpOffset > length || interpSize > length - interpOffset)
                throw new IOException("invalid or missing PT_INTERP segment");
            byte[] bytes = new byte[(int) interpSize];
            file.seek(interpOffset);
            file.readFully(bytes);
            if (bytes[bytes.length - 1] != 0) throw new IOException("PT_INTERP is not NUL terminated");
            for (int i = 0; i < bytes.length - 1; i++)
                if (bytes[i] == 0) throw new IOException("PT_INTERP contains an embedded NUL");
            return new String(bytes, 0, bytes.length - 1, StandardCharsets.UTF_8);
        }
    }

    private static int u16(byte[] bytes, int at) { return (bytes[at] & 0xff) | ((bytes[at + 1] & 0xff) << 8); }
    private static long u32(byte[] bytes, int at) {
        return (bytes[at] & 0xffL) | ((bytes[at + 1] & 0xffL) << 8)
                | ((bytes[at + 2] & 0xffL) << 16) | ((bytes[at + 3] & 0xffL) << 24);
    }
    private static long u64(byte[] bytes, int at) throws IOException {
        long result = 0;
        for (int i = 7; i >= 0; i--) result = (result << 8) | (bytes[at + i] & 0xffL);
        if (result < 0) throw new IOException("ELF64 field exceeds signed file offsets");
        return result;
    }
    private static void write64(RandomAccessFile file, long value) throws IOException {
        for (int i = 0; i < 8; i++) { file.write((int) value & 0xff); value >>>= 8; }
    }
    private static String sha256(File file) throws IOException {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            try (DigestInputStream in = new DigestInputStream(new java.io.FileInputStream(file), d)) {
                byte[] buffer = new byte[64 * 1024];
                while (in.read(buffer) >= 0) { }
            }
            StringBuilder out = new StringBuilder(64);
            for (byte b : d.digest()) out.append(String.format(Locale.US, "%02x", b & 0xff));
            return out.toString();
        } catch (NoSuchAlgorithmException e) { throw new IOException("SHA-256 is unavailable", e); }
    }
}
