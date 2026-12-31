package ru.m65.player.r53beta;

                                                                                 
                                                                             
   
final class SampledProgress {
    static final SampledProgress EMPTY = new SampledProgress(0, 0, 0f, false, 0);
                                                                                 
                                                                                
    private static final long WAV_TAIL_ESTIMATE_MS = 350;
    final long elapsedMs, durationMs;
    private final long labelDurationMs;
    private final boolean reference;
    final float fraction;
    final boolean exact;

    private SampledProgress(long elapsedMs, long durationMs, float fraction, boolean exact, long labelDurationMs) {
        this(elapsedMs,durationMs,fraction,exact,labelDurationMs,false);
    }
    private SampledProgress(long elapsedMs,long durationMs,float fraction,boolean exact,long labelDurationMs,boolean reference){
        this.reference=reference;
        this.elapsedMs = elapsedMs;
        this.durationMs = durationMs;
        this.fraction = fraction;
        this.exact = exact;
        this.labelDurationMs = labelDurationMs;
    }

                                                                             
                                                                             
                                                                             
    String displayTime() {
        if(reference){
            if (labelDurationMs <= 0) return PlayerLayout.progressTime(0, 0);
            String elapsed=PlayerLayout.time(elapsedMs);
            return elapsed+" / "+PlayerLayout.time(((labelDurationMs+999)/1000)*1000);
        }
        if (labelDurationMs < 0) return PlayerLayout.time(elapsedMs) + " / 0:00";
        if (labelDurationMs == 0) return PlayerLayout.progressTime(0, 0);
        long total = (labelDurationMs / 1000 + (labelDurationMs % 1000 == 0 ? 0 : 1)) * 1000;
        long elapsed = exact && fraction == 1f ? total : Math.min(elapsedMs, total - 1000);
        return PlayerLayout.progressTime(elapsed, total);
    }

                                                                    
    SampledProgress stopped() {
        return labelDurationMs > 0
                ? new SampledProgress(0,durationMs,0f,exact,labelDurationMs,reference)
                : EMPTY;
    }
    boolean hasDisplayDuration() { return labelDurationMs > 0; }

    static SampledProgress midiClock(long originalMs,long playedMs,int durationMs){
        if (durationMs <= 0) return referenceClock(MidiTimeline.position(originalMs, playedMs, 0), 0);
        long position = MidiTimeline.position(originalMs, playedMs, durationMs);
        return new SampledProgress(position,durationMs,(float)((double)position/durationMs),true,durationMs);
    }
    static SampledProgress referenceClock(long elapsedMs,int fixedMs){
        long elapsed=Math.max(0,elapsedMs);
        float fraction=fixedMs<=0?0f:(float)Math.min(1.0,(double)elapsed/fixedMs);
        return new SampledProgress(elapsed,Math.max(0,fixedMs),fraction,false,fixedMs,true);
    }

    static SampledProgress soundClock(long played,int stableDurationMs,boolean finishedRendering) {
        if(stableDurationMs<=0)
            return new SampledProgress(Math.max(0,played)*1000L/48000,0,0f,false,-1);
        long frames=(long)stableDurationMs*48;
        return of(48000,stableDurationMs,false,played,finishedRendering?frames:-1,0,-1);
    }

    static SampledProgress of(int rate, int nominalMs, boolean wave, long played,
                              long finalFrames, long renderedFrames, long previousFrames) {
        if (rate <= 0) return EMPTY;
        final boolean exact = finalFrames >= 0;
        long nominal = Math.max(0L, nominalMs) * rate / 1000;
        long total;
        if (exact) {
            total = finalFrames;
        } else {
            long estimate = previousFrames >= 0 ? previousFrames : nominal;
            if (previousFrames < 0 && wave && nominal > 0)
                estimate += WAV_TAIL_ESTIMATE_MS * rate / 1000;
            long lower = Math.max(0L, Math.max(played, renderedFrames));
                                                                                 
            total = lower == 0 ? estimate : Math.max(estimate, lower + 1);
        }
        if (total <= 0) return exact ? new SampledProgress(0, 0, 0f, true, 0) : EMPTY;
        long current = Math.min(total, Math.max(0L, played));
        long elapsedMs = current * 1000 / rate;
        long durationMs = total * 1000 / rate;
                                                                            
                                                                                
                                                                                 
        if (!wave && nominal > 0 && Math.abs(total - nominal) <= rate / 100) {
            durationMs = Math.max(durationMs, (long) nominalMs);
            if (exact && current == total) elapsedMs = durationMs;
        }
        float fraction = (float) ((double) current / total);
        if (!exact) fraction = Math.min(0.99f, fraction);
        else if (current < total) fraction = Math.min(Math.nextDown(1f), fraction);
        return new SampledProgress(elapsedMs, durationMs, fraction, exact,
                nominalMs > 0 ? nominalMs : durationMs);
    }
}
