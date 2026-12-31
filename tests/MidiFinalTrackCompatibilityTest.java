package ru.m65.player.r53beta;
import java.io.IOException;
import java.util.Arrays;
public final class MidiFinalTrackCompatibilityTest {
    private static void check(boolean yes) {
        if (!yes) throw new AssertionError();
    }
    private static void reject(byte[] data) throws Exception {
        try {
            YamahaPlaybackDuration.forMidi(data);
            throw new AssertionError("invalid input accepted");
        } catch (IOException expected) {}
    }
    public static void main(String[] args) throws Exception {
        byte[] clean={'M','T','h','d',0,0,0,6,0,0,0,1,0,48,
                'M','T','r','k',0,0,0,12,0,(byte)144,60,100,48,(byte)128,60,0,0,(byte)255,47,0};
        byte[] over=clean.clone(); over[21]=20;
        check(Arrays.equals(clean,YamahaPlaybackDuration.forMidi(over).bytes));
        check(YamahaPlaybackDuration.forMidi(over).musicMs==500 && over[21]==20);
        byte[] notFinal=over.clone(); notFinal[9]=1; notFinal[11]=2;
        reject(notFinal);
        byte[] bad=over.clone(); bad[25]=(byte)240;
        reject(bad);
        byte[] embedded=over.clone(); embedded[23]=(byte)255; embedded[24]=1; embedded[25]=8;
        reject(embedded);
        byte[] nul=clean.clone(); nul[0]=0;
        check(Arrays.equals(clean,YamahaPlaybackDuration.forMidi(MidiSeekSlice.forPlayback(nul)).bytes) && nul[0]==0);
        nul[25]=(byte)240;
        reject(MidiSeekSlice.forPlayback(nul));
        System.out.println("MidiFinalTrackCompatibilityTest PASS");
    }
}
