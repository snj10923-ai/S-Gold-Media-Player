package ru.m65.player.r53beta;

                                                                            
                                                                              
final class RingtoneGapScan {
    static final int GAP_SECONDS = 10;
    private final long gapFrames;
    private long position, lastSignal=-1, end=-1;
    RingtoneGapScan(int rate) {
        if (rate!=32000 && rate!=48000) throw new IllegalArgumentException();
        gapFrames=(long)rate*GAP_SECONDS;
    }
    void consume(byte[] stereoS16) {
        if ((stereoS16.length&3)!=0) throw new IllegalArgumentException();
        for (int i=0;end<0 && i<stereoS16.length;i+=4) {
            position++;
            if ((stereoS16[i]|stereoS16[i+1]|stereoS16[i+2]|stereoS16[i+3])!=0)
                lastSignal=position;
            else if (lastSignal>=0 && position-lastSignal>=gapFrames) end=lastSignal;
        }
    }
    long detectedEnd(){return end;}
    long observedThrough(){return position;}
    long trueEndIfStreamCompleted(){return end>=0 ? end : lastSignal;}
}
