package ru.m65.player.r53beta;
import java.nio.file.*;
import java.util.Arrays;
import java.io.IOException;
public final class MidiSeekSliceTest {
    private static void yes(boolean v) { if(!v) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        byte[] source=Files.readAllBytes(Paths.get(args[0],"full.mid")), safe=source.clone();
        MidiSeekSlice.Result f=MidiSeekSlice.at(source,542), g=MidiSeekSlice.at(source,1563),
                b=MidiSeekSlice.at(source,542);
        yes(Math.abs(f.originMs-542)<=1 && Math.abs(g.originMs-1563)<=1);
        yes(Arrays.equals(f.bytes,b.bytes) && !Arrays.equals(f.bytes,g.bytes));
        yes(Arrays.equals(safe,source) && Arrays.equals(source,MidiSeekSlice.at(source,0).bytes));
        try { MidiSeekSlice.at(source,9000); throw new AssertionError(); } catch(IOException expected) { }
        try { MidiSeekSlice.at(new byte[]{1,2,3},400); throw new AssertionError(); } catch(IOException expected) { }
        try { MidiSeekSlice.at(Arrays.copyOfRange(source,0,source.length-1),400); throw new AssertionError(); } catch(IOException expected) { }
        Files.write(Paths.get(args[1],"forward1.mid"),f.bytes);
        Files.write(Paths.get(args[1],"forward2.mid"),g.bytes);
        Files.write(Paths.get(args[1],"backward.mid"),b.bytes);
        Files.write(Paths.get(args[1],"full.mid"),source);
        System.out.println("MIDI slicer: forward, backward, invalid input and source preservation PASS offsets="+f.originMs+","+g.originMs);
    }
}
