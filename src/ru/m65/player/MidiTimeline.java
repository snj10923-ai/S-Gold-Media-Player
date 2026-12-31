package ru.m65.player.r53beta;

                                                                       
final class MidiTimeline {
    static final float BAR_X = 17f, BAR_Y = 101f, BAR_W = 97f, BAR_H = 16f;
    private MidiTimeline() { }
    static long position(long originalMs, long playedMs, long durationMs) {
        long start = Math.max(0L, originalMs), played = Math.max(0L, playedMs);
        long limit = durationMs > 0 ? durationMs : Long.MAX_VALUE;
        start = Math.min(start, limit);
        return start + Math.min(played, limit - start);
    }
    static boolean hit(float x, float y) {
        return x >= BAR_X && x <= BAR_X+BAR_W && y >= BAR_Y && y <= BAR_Y+BAR_H;
    }
    static long target(float x, long durationMs) {
        if (durationMs <= 0 || Float.isNaN(x)) return 0L;
        double fraction = ((double)x - BAR_X) / BAR_W;
        return Math.round(durationMs * Math.max(0d, Math.min(1d, fraction)));
    }
}
