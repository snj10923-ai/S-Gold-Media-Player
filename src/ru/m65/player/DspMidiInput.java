package ru.m65.player.r53beta;

                                                                                    
final class DspMidiInput {
    private DspMidiInput() {}

    static byte[] prepare(byte[] file) {
        return skipEmptyInitialPorts(YamahaPlaybackDuration.teakLiteMidiPlaybackBytes(file));
    }

    private static int word(byte[] b, int p) {
        return (b[p] & 255) << 24 | (b[p+1] & 255) << 16 | (b[p+2] & 255) << 8 | (b[p+3] & 255);
    }

    static byte[] skipEmptyInitialPorts(byte[] b) {
        if (b == null || b.length < 14 || b.length > 256 * 1024 ||
                word(b, 0) != 0x4d546864 || word(b, 4) != 6 ||
                b[8] != 0 || (b[9] != 0 && b[9] != 1)) return b;
        int tracks = (b[10] & 255) * 256 + (b[11] & 255);
        if (tracks == 0 || tracks > 32 || (b[9] == 0 && tracks != 1)) return b;
        byte[] out = b;
        int p = 14;
        for (int i = 0; i < tracks; i++) {
            if (p > b.length - 8 || word(b, p) != 0x4d54726b) return b;
            int len = word(b, p + 4);
            p += 8;
            if (len < 4 || len > b.length - p) return b;
                                                                        
                                                                        
                                                                                  
            if (len >= 8 && word(b, p) == 0x00ff2100) {
                if (out == b) out = b.clone();
                out[p + 2] = 0x01;
            }
            p += len;
        }
        return p == b.length ? out : b;
    }
}
