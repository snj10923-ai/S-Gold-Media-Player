package ru.m65.player.r53beta;

                                                                               
final class ReferenceDuration {
    private volatile boolean cancelled;
    private boolean fallback;
    private int fixedMs;
    private boolean midiScore;
    void cancel(){cancelled=true;}
    boolean cancelled(){return cancelled;}
    synchronized void accept(int ms){
        if(!cancelled&&fixedMs==0&&!fallback&&ms>0&&ms<=Ma7ReferenceDurationWorker.MAX_MS)fixedMs=ms;
    }
    synchronized void acceptMidiScore(int ms){
        if(!cancelled&&fixedMs==0&&!fallback&&ms>0&&ms<=Ma7ReferenceDurationWorker.MAX_MS){
            fixedMs=ms; midiScore=true;
        }
    }
    synchronized void fail(int ms){
        if(cancelled||fixedMs>0)return;
        fallback=true;
        if(ms>0)fixedMs=ms;
    }
    synchronized String sourceLabel(){return fixedMs>0?(fallback?"RES":midiScore?"MIDI":"MA7"):(fallback?"RES":"...");}
    synchronized int displayMs(int legacyCandidate){
        if(!cancelled&&fallback&&fixedMs==0&&legacyCandidate>0)fixedMs=legacyCandidate;
        return fixedMs;
    }
}
