package ru.m65.player.r53beta;

                                                                                       
final class Ma7MmfUiClock {
    private static final long RATE=48000, NS_PER_SECOND=1000000000L;
    private long base=-1, last=0, readAt=0;
    private boolean started;

    static int firstSignalFrame(byte[] pcm) {
        for(int i=0;i+3<pcm.length;i+=4)
            if((pcm[i]|pcm[i+1]|pcm[i+2]|pcm[i+3])!=0)return i/4;
        return -1;
    }

    static int audibleDurationMs(int reportedMs,long onsetFrames) {
        if(reportedMs<=0)return 0;
        long remaining=(long)reportedMs*RATE-onsetFrames*1000L;
        return remaining>0?(int)((remaining+RATE-1)/RATE):0;
    }

    synchronized void reset() {
        base=-1; last=readAt=0; started=false;
    }

    synchronized long sample(long repBase,long onset,long raw,long tsFrame,long tsNs,long now,boolean paused) {
        if(repBase!=base){reset();base=repBase;}
        if(paused){readAt=now;return last;}
        if(onset<repBase || raw<=onset){readAt=now;return last;}
        long age=now-tsNs;
        boolean valid=tsFrame>0 && tsFrame<=raw && tsNs>0 && age>=0 && age<=NS_PER_SECOND;
        if(!started && !valid){readAt=now;return 0;}
        long target;
        if(valid){
            target=Math.max(0,Math.min(raw,tsFrame+age*RATE/NS_PER_SECOND)-onset);
            if(!started && target==0){readAt=now;return 0;}
            started=true;
        }else{
            long gap=readAt>0 ? Math.max(0,Math.min(NS_PER_SECOND,now-readAt)) : 0;
            target=Math.min(raw-onset,last+gap*RATE/NS_PER_SECOND);
        }
        last=Math.max(last,target);readAt=now;return last;
    }
}
