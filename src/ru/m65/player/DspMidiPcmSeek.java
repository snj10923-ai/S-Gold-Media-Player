package ru.m65.player.r53beta;

                                                                                     
final class DspMidiPcmSeek {
    static final long HISTORY_MS = 60_000L;
    private static final long MAX_UI_MS = Integer.MAX_VALUE;
    private DspMidiPcmSeek() { }

                                                                      
                                                                      
    static int availability(long frame,long rendered,boolean ended,long nanosLeft){
        if(nanosLeft<=0)return -1;
        if(frame<rendered)return 1;
        return ended?-1:0;
    }

    static long lookAheadEnd(long rendered, int rate){
                                                                                      
        if(rendered<0 || rate<=0)return rendered;
        long extra=rate*3L;
        return rendered>Long.MAX_VALUE-extra?Long.MAX_VALUE:rendered+extra;
    }

    static long pruneBefore(long queued, int rate) {
        return rate > 0 ? Math.max(0, queued - (long) rate * HISTORY_MS / 1000L) : queued;
    }

                                                                                        
    static long targetFrame(long targetMs, long midiOriginMs, int rate, long repetitionStart,
                            long repetitionFrames, long retainedStart, long renderedEnd) {
        if (rate <= 0 || targetMs < 0 || targetMs > MAX_UI_MS || midiOriginMs < 0
                || targetMs < midiOriginMs || repetitionStart < 0 || repetitionFrames < -1
                || retainedStart < 0 || renderedEnd < retainedStart) return -1;
                                                                               
        long relative = (targetMs - midiOriginMs) * rate / 1000L;
        if ((repetitionFrames >= 0 && relative >= repetitionFrames)
                || relative > Long.MAX_VALUE - repetitionStart) return -1;
        long absolute = repetitionStart + relative;
        return absolute >= retainedStart && absolute < renderedEnd ? absolute : -1;
    }
}
