package ru.m65.player.r53beta;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

public final class DspMidiPcmSeekTest {
    private static void expect(long got,long want) {
        if(got!=want) throw new AssertionError(got+" != "+want);
    }
    private static long target(long ms,long origin,long first,long length,long retained,long end) {
        return DspMidiPcmSeek.targetFrame(ms,origin,32000,first,length,retained,end);
    }
    public static void main(String[] args) throws Exception {
        expect(DspMidiPcmSeek.availability(64000,32000,false,850000000),0);
        expect(DspMidiPcmSeek.availability(64000,65000,false,500000000),1);
        expect(DspMidiPcmSeek.availability(64000,65000,false,0),-1);
        expect(DspMidiPcmSeek.availability(64000,32000,true,500000000),-1);
        expect(DspMidiPcmSeek.lookAheadEnd(32000,32000),128000);
        expect(DspMidiPcmSeek.lookAheadEnd(Long.MAX_VALUE-5,32000),Long.MAX_VALUE);
        expect(target(2000,0,0,-1,0,DspMidiPcmSeek.lookAheadEnd(32000,32000)),64000);
        expect(target(4100,0,0,-1,0,DspMidiPcmSeek.lookAheadEnd(32000,32000)),-1);
        expect(DspMidiPcmSeek.pruneBefore(32_000L*65,32000),160000);
        expect(DspMidiPcmSeek.pruneBefore(32_000L*5,32000),0);
        expect(target(2000,0,120000,100000,120000,250000),184000);
        expect(target(31000,30000,120000,100000,120000,250000),152000);
        expect(target(29999,30000,120000,100000,120000,250000),-1);
        expect(target(2000,0,120000,100000,185000,250000),-1);
        expect(target(2000,0,120000,100000,120000,184000),-1);
        expect(target(3125,0,120000,100000,120000,250000),-1);
        expect(target(2000,0,Long.MAX_VALUE-1,100000,0,Long.MAX_VALUE),-1);
        expect(target(Long.MAX_VALUE,0,0,-1,0,Long.MAX_VALUE),-1);
        expect(DspMidiPcmSeek.targetFrame(0,0,0,0,-1,0,1),-1);
        expect(MidiTimeline.position(30000,1000,90000),31000);
        if(args.length==2) {
            Path oracle=Paths.get(args[0]);
            byte[] control=Files.readAllBytes(oracle);
            try(RandomAccessFile saved=new RandomAccessFile(args[1],"r")) {
                for(long ms:new long[]{1200,6000,3000,1200}) {
                    long abs=target(ms,0,0,-1,0,saved.length()/2);
                    if(abs<0) throw new AssertionError(ms+" not cached");
                    saved.seek(abs*2);
                    byte[] sample=new byte[16000];
                    saved.readFully(sample);
                    if(!Arrays.equals(sample,Arrays.copyOfRange(control,(int)abs*2,(int)abs*2+sample.length)))
                        throw new AssertionError("DSP PCM at "+ms);
                }
            }
        }
        System.out.println("DSP MIDI window, repeat/slice origin, expiration/overflow and exact PCM: PASS");
    }
}
