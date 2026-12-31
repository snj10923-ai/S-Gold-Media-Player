package ru.m65.player.r53beta;
import java.io.*;
import java.util.Arrays;
import static ru.m65.player.r53beta.MidiSeekCompatibilityTest.*;
public final class MidiSeekLegacyTest {
 static void reject(byte[] data,long time)throws Exception {
  try { MidiSeekSlice.at(data,time); } catch(IOException expected) {return;}
  throw new AssertionError("Unexpectedly accepted");
 }
 public static void main(String[] args)throws Exception {
  ByteArrayOutputStream tr=new ByteArrayOutputStream();
  ev(tr,0,144,60,90);ev(tr,120,255,1,2,'%','+');
  ev(tr,120,64,80);ev(tr,120,128,64,0);
  ev(tr,480,144,68,85);ev(tr,480,128,68,0);ev(tr,0,255,47,0);
  byte[] midi=midi(480,tr);
  byte[] edited=MidiSeekSlice.at(midi,150).bytes;
  yes(has(edited,(byte)144,(byte)64,(byte)80));
  byte[] unsupported=midi.clone();
  for(int i=22;i<unsupported.length;i++) if(unsupported[i]=='%')unsupported[i]='q';
  reject(unsupported,150);
  byte[] badLength=midi.clone();
  badLength[21]=(byte)((badLength[21]&255)+40);
  yes(Arrays.equals(edited,MidiSeekSlice.at(badLength,150).bytes));
  reject(Arrays.copyOf(badLength,badLength.length-1),150);
  byte[] text="  <SCRIPT LANGUAGE=\"JavaScript\"></SCRIPT>\r\n".getBytes("US-ASCII");
  byte[] extra=Arrays.copyOf(midi,midi.length+text.length);
  System.arraycopy(text,0,extra,midi.length,text.length);
  yes(Arrays.equals(edited,MidiSeekSlice.at(extra,150).bytes));
  byte[] futureTrack=Arrays.copyOf(midi,midi.length+midi.length-14);
  System.arraycopy(midi,14,futureTrack,midi.length,midi.length-14);
  futureTrack[futureTrack.length-6]^=1;                          
  reject(futureTrack,150);
  System.out.println("Legacy karaoke, complete track footer, oversized last track, and truncated/ambiguous negatives: PASS");
 }
}
