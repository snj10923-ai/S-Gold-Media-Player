package ru.m65.player.r53beta;
import java.nio.file.*;
public class MidiRepairNoticeTest {
 static void check(boolean ok) { if(!ok) throw new AssertionError(); }
 public static void main(String[] args)throws Exception {
  byte[] clean={'M','T','h','d',0,0,0,6,0,0,0,1,0,48,
   'M','T','r','k',0,0,0,12,0,(byte)144,60,100,48,(byte)128,60,0,0,(byte)255,47,0};
  check(YamahaPlaybackDuration.forMidi(clean).repairFlags==0);
  check(MidiRepairNotice.label(0)==null);
  byte[] header=clean.clone();header[0]=0;
  check(MidiRepairNotice.restoredHeader(header,MidiSeekSlice.forPlayback(header))==MidiRepairNotice.HEADER&&header[0]==0);
  byte[] track=clean.clone();track[21]=20;
  check("MTRK!".equals(MidiRepairNotice.label(YamahaPlaybackDuration.forMidi(track).repairFlags)));
  check("MTHD!".equals(MidiRepairNotice.label(MidiRepairNotice.HEADER)));
  check("MTHD! MTRK!".equals(MidiRepairNotice.label(MidiRepairNotice.HEADER|MidiRepairNotice.TRACK)));
  check(track[21]==20);
  System.out.println("MTHD/MTRK flags, combined display, clean MIDI and unchanged originals: PASS");
 }
}
