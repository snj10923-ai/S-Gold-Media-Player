package ru.m65.player.r53beta;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

                                                                                      
final class YamahaRuntimeArchive {
    interface SymlinkCreator { void create(String target, File link) throws IOException; }
    interface SymlinkInspector { boolean isLink(File path) throws IOException; }
    private static final int BLOCK = 512;
    private static final long MAX_ENTRIES = 100000;
    private static final long MAX_EXPANDED_BYTES = 2L * 1024 * 1024 * 1024;

    private YamahaRuntimeArchive() { }

    static long extract(InputStream source, File destination, SymlinkCreator symlinks, SymlinkInspector inspector) throws IOException {
        if (source == null || destination == null || symlinks == null || inspector == null) throw new NullPointerException();
        if (!destination.isDirectory() && !destination.mkdirs()) throw new IOException("cannot create runtime staging directory");
                                                                                           
                                                                                                   
        destination = destination.getCanonicalFile();
        final String root = destination.getPath();
        BufferedInputStream in = new BufferedInputStream(source, 64 * 1024);
        byte[] header = new byte[BLOCK];
        long entries = 0, total = 0;
        boolean ended = false;
        while (readBlock(in, header, entries)) {
            if (isZero(header)) {
                if (!readBlock(in, header, entries) || !isZero(header)) throw new IOException("truncated USTAR end marker");
                ended = true;
                break;
            }
            if (++entries > MAX_ENTRIES) throw new IOException("runtime archive has too many entries");
            verifyChecksum(header);
            String name = stringField(header, 0, 100);
            String prefix = stringField(header, 345, 155);
            if (!prefix.isEmpty()) name = prefix + "/" + name;
            name = trimLeadingDotSlash(name);
            if (name.isEmpty() || name.startsWith("/") || name.indexOf('\0') >= 0)
                throw new IOException("invalid runtime entry path");
            for (String part : name.split("/", -1))
                if (part.isEmpty() || part.equals(".") || part.equals(".."))
                    throw new IOException("invalid runtime entry path: " + name);
            long size = octal(header, 124, 12);
            if (size < 0 || size > MAX_EXPANDED_BYTES - total) throw new IOException("runtime archive size limit exceeded");
            int mode = (int) octal(header, 100, 8);
            int type = header[156] & 0xff;
            String link = stringField(header, 157, 100);
            File out = new File(destination, name);
            assertInside(root, out);
            ensureParentInside(root, out.getParentFile(), inspector);

            if (type == 0 || type == '0') {
                writeFile(in, out, size, mode, root, inspector);
                total += size;
            } else if (type == '5') {
                if (size != 0) throw new IOException("directory entry has content");
                if (inspector.isLink(out)) throw new IOException("runtime directory is a symlink: " + name);
                if (!out.isDirectory() && !out.mkdirs()) throw new IOException("cannot create runtime directory: " + name);
                out.setReadable(true, false);
                out.setExecutable(true, false);
            } else if (type == '2') {
                if (size != 0 || link.isEmpty()) throw new IOException("invalid runtime symlink: " + name);
                                                                                              
                                                                   
                if (name.equals("home/xuser/.wine/dosdevices/z:")
                        || name.equals("rootfs/home/xuser/.wine/dosdevices/z:")) link = "../../../../";
                assertLinkInside(root, out.getParentFile(), link);
                if (out.exists() || inspector.isLink(out)) throw new IOException("duplicate runtime path: " + name);
                symlinks.create(link, out);
            } else {
                throw new IOException("unsupported USTAR entry type " + type + " at " + name);
            }
            skipPadding(in, size);
        }
        if (!ended) throw new EOFException("runtime archive has no USTAR end marker");
        return total;
    }

    private static void writeFile(InputStream in, File out, long size, int mode, String root, SymlinkInspector inspector) throws IOException {
        File parent = out.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create runtime parent");
        ensureParentInside(root, parent, inspector);
        if (!out.createNewFile()) throw new IOException("duplicate runtime path: " + out.getPath());
        try (OutputStream file = new BufferedOutputStream(new FileOutputStream(out), 64 * 1024)) {
            byte[] buf = new byte[64 * 1024];
            long left = size;
            while (left > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) throw new EOFException("truncated runtime file: " + out.getName());
                if (n == 0) continue;
                file.write(buf, 0, n);
                left -= n;
            }
        }
        out.setReadable((mode & 0444) != 0, false);
        out.setWritable((mode & 0222) != 0, false);
        if ((mode & 0111) != 0) out.setExecutable(true, false);
    }

    private static void ensureParentInside(String root, File parent, SymlinkInspector inspector) throws IOException {
        if (parent == null) throw new IOException("runtime entry has no parent");
        String path = parent.getCanonicalPath();
        if (!path.equals(root) && !path.startsWith(root + File.separator)) throw new IOException("runtime parent escapes staging directory");
                                                                                           
        for (File p = parent; p == null || !p.getPath().equals(root); p = p.getParentFile()) {
            if (p == null || inspector.isLink(p)) throw new IOException("runtime parent is a symlink: " + parent);
        }
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create runtime parent: " + path);
    }

    private static void assertInside(String root, File path) throws IOException {
        String canonical = path.getCanonicalPath();
        if (!canonical.equals(root) && !canonical.startsWith(root + File.separator)) throw new IOException("runtime path escapes staging directory");
    }

    private static void assertLinkInside(String root, File parent, String target) throws IOException {
        if (target.startsWith("/")) throw new IOException("absolute symlink is not valid in app-private runtime");
        String rootPath = new File(root).getCanonicalPath();
        String targetPath = new File(parent, target).getCanonicalPath();
        if (!targetPath.equals(rootPath) && !targetPath.startsWith(rootPath + File.separator))
            throw new IOException("runtime symlink escapes staging directory");
    }

    private static void skipPadding(InputStream in, long size) throws IOException {
        long padding = (BLOCK - (size % BLOCK)) % BLOCK;
        while (padding > 0) {
            long n = in.skip(padding);
            if (n <= 0) {
                if (in.read() < 0) throw new EOFException("truncated USTAR padding");
                n = 1;
            }
            padding -= n;
        }
    }

    private static boolean readBlock(InputStream in, byte[] block, long entries) throws IOException {
        int offset = 0;
        while (offset < block.length) {
            int n = in.read(block, offset, block.length - offset);
            if (n < 0) {
                if (offset == 0) return false;
                throw new EOFException("truncated USTAR header after " + entries + " entries (" + offset + " bytes)");
            }
            if (n > 0) offset += n;
        }
        return true;
    }

    private static boolean isZero(byte[] block) {
        for (byte b : block) if (b != 0) return false;
        return true;
    }

    private static String stringField(byte[] block, int offset, int length) {
        int end = offset;
        while (end < offset + length && block[end] != 0) end++;
        return new String(block, offset, end - offset, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static long octal(byte[] block, int offset, int length) throws IOException {
        int end = offset + length;
        while (offset < end && (block[offset] == 0 || block[offset] == ' ')) offset++;
        long value = 0;
        boolean any = false;
        while (offset < end && block[offset] >= '0' && block[offset] <= '7') {
            any = true;
            if (value > (Long.MAX_VALUE >> 3)) throw new IOException("USTAR numeric overflow");
            value = (value << 3) | (block[offset++] - '0');
        }
        return any ? value : 0;
    }

    private static void verifyChecksum(byte[] header) throws IOException {
        long stored = octal(header, 148, 8), sum = 0;
        for (int i = 0; i < header.length; i++) sum += i >= 148 && i < 156 ? 32 : (header[i] & 0xff);
        if (stored != sum) throw new IOException("USTAR header checksum mismatch");
    }

    private static String trimLeadingDotSlash(String name) {
        while (name.startsWith("./")) name = name.substring(2);
        while (name.endsWith("/") && name.length() > 1) name = name.substring(0, name.length() - 1);
        return name;
    }
}
