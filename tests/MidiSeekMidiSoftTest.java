package ru.m65.player.r53beta;
import java.io.*;
import static ru.m65.player.r53beta.MidiSeekCompatibilityTest.*;
public final class MidiSeekMidiSoftTest {
 static byte[] input(int kind)throws Exception{
    ByteArrayOutputStream tr=new ByteArrayOutputStream();
    ev(tr,0,240,7,0,32,36,0,kind,'C',247);
    ev(tr,0,144,60,90);ev(tr,240,128,60,0);
    ev(tr,960,240,6,0,32,36,0,8,247);
    ev(tr,0,144,64,100);ev(tr,240,128,64,0);ev(tr,0,255,47,0);
    return midi(480,tr);
 }
 public static void main(String[] args)throws Exception{
    byte[] output=MidiSeekSlice.at(input(1),500).bytes;
    yes(!has(output,(byte)240,(byte)7,(byte)0,(byte)32,(byte)36,(byte)0,(byte)1));
    yes(has(output,(byte)240,(byte)6,(byte)0,(byte)32,(byte)36,(byte)0,(byte)8,(byte)247));
    for(int id:new int[]{2,3,8,9}) {
      try {MidiSeekSlice.at(input(id),500); throw new AssertionError(id);}
      catch(IOException expected) {yes(expected.getMessage().contains("prior MIDI SysEx"));}
    }
    System.out.println("MidiSoft display-only prefix omitted; future sync preserved; unknown and malformed rejected: PASS");
 }
}
