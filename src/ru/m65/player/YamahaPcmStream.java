package ru.m65.player.r53beta;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

                                                                                        
final class YamahaPcmStream {
    static final int RATE = 32000;
    static final int CHANNELS = 2;
    static final int BYTES_PER_SAMPLE = 2;
    static final int MAX_BLOCK_FRAMES = 640;
    private static final int HEADER_BYTES = 24;

    final int rate;
    final int channels;
    final int encoding;
    final int blockLimit;
    private final InputStream input;
    private boolean ended;

    private YamahaPcmStream(InputStream input, int expectedRate) throws IOException {
        if (input == null) throw new NullPointerException("input");
        this.input = input;
        byte[] h = new byte[HEADER_BYTES];
        readFully(input, h, 0, h.length, "YPCM header");
        if (h[0] != 'Y' || h[1] != 'P' || h[2] != 'C' || h[3] != 'M')
            throw new IOException("invalid YPCM magic");
        int version = u16(h, 4), headerBytes = u16(h, 6);
        rate = (int) u32(h, 8);
        channels = u16(h, 12);
        encoding = u16(h, 14);
        blockLimit = (int) u32(h, 16);
        long flags = u32(h, 20);
        if (version != 1 || headerBytes != HEADER_BYTES || rate != expectedRate || channels != CHANNELS
                || encoding != 1 || blockLimit != MAX_BLOCK_FRAMES || flags != 0)
            throw new IOException("unsupported YPCM v1 parameters");
    }

    static YamahaPcmStream open(InputStream input) throws IOException {
        return new YamahaPcmStream(input, RATE);
    }

    static YamahaPcmStream open(InputStream input, int expectedRate) throws IOException {
        if (expectedRate != 32000 && expectedRate != 48000)
            throw new IllegalArgumentException("unsupported expected Yamaha sample rate");
        return new YamahaPcmStream(input, expectedRate);
    }

                                                                                      
    byte[] readBlock() throws IOException {
        if (ended) return null;
        byte[] countBytes = new byte[4];
        int first = input.read();
        if (first < 0) throw new EOFException("YPCM stream ended before end marker");
        countBytes[0] = (byte) first;
        readFully(input, countBytes, 1, 3, "YPCM frame count");
        long frames = u32(countBytes, 0);
        if (frames == 0) {
            ended = true;
            return null;
        }
        if (frames > blockLimit) throw new IOException("YPCM block exceeds declared limit: " + frames);
        long byteCount = frames * channels * BYTES_PER_SAMPLE;
        if (byteCount > Integer.MAX_VALUE) throw new IOException("YPCM block size overflow");
        byte[] pcm = new byte[(int) byteCount];
        readFully(input, pcm, 0, pcm.length, "YPCM PCM block");
        return pcm;
    }

    boolean ended() { return ended; }

                                                                                           
    void requireEndOfInput() throws IOException {
        if (!ended) throw new IllegalStateException("YPCM end marker has not been read");
        if (input.read() != -1) throw new IOException("trailing bytes after YPCM end marker");
    }

    private static int u16(byte[] b, int p) {
        return (b[p] & 255) | ((b[p + 1] & 255) << 8);
    }

    private static long u32(byte[] b, int p) {
        return (b[p] & 255L) | ((b[p + 1] & 255L) << 8)
                | ((b[p + 2] & 255L) << 16) | ((b[p + 3] & 255L) << 24);
    }

    private static void readFully(InputStream in, byte[] out, int off, int len, String what) throws IOException {
        int end = off + len;
        while (off < end) {
            int n = in.read(out, off, end - off);
            if (n < 0) throw new EOFException("truncated " + what);
            if (n == 0) {
                int one = in.read();
                if (one < 0) throw new EOFException("truncated " + what);
                out[off++] = (byte) one;
            } else {
                off += n;
            }
        }
    }
}
