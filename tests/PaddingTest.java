package ru.m65.player.r53beta;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
public final class PaddingTest {
 static void check(boolean v) { if(!v) throw new AssertionError(); }
 static byte[] join(byte[] a,byte[] b)throws Exception { ByteArrayOutputStream o=new ByteArrayOutputStream();o.write(a);o.write(b);return o.toByteArray(); }
 static byte[] make(byte[] content)throws Exception {
  ByteArrayOutputStream o=new ByteArrayOutputStream();DataOutputStream d=new DataOutputStream(o);
  d.writeBytes("MThd");d.writeInt(6);d.writeShort(0);d.writeShort(1);d.writeShort(48);
  d.writeBytes("MTrk");d.writeInt(content.length);d.write(content);return o.toByteArray();
 }
 static void rejects(byte[] bytes)throws Exception {try { YamahaPlaybackDuration.forMidi(bytes);throw new AssertionError("accepted unsafe input"); }catch(IOException expected){}}
 public static void main(String[] args)throws Exception {
  byte[] body={0,(byte)0x90,60,100,48,(byte)0x80,60,0,0,(byte)255,47,0};
  byte[] clean=make(body), pad={0,(byte)0xff,47,0,0,26};
  check(YamahaPlaybackDuration.forMidi(clean).bytes==clean);
  byte[] normalExtension=join(clean,new byte[]{'J','U','N','K',0,0,0,1,42});
  check(YamahaPlaybackDuration.forMidi(normalExtension).bytes==normalExtension);
  for(byte[] original:new byte[][]{
   make(join(body,pad)),join(clean,new byte[]{13,10}),
   join(clean,"  <SCRIPT LANGUAGE='JavaScript'></SCRIPT>".getBytes(StandardCharsets.US_ASCII)),
   join(make(join(body,pad)),new byte[]{13,10})}) {
   byte[] snapshot=original.clone();YamahaPlaybackDuration.MidiInput actual=YamahaPlaybackDuration.forMidi(original);
   check(Arrays.equals(original,snapshot));check(Arrays.equals(clean,actual.bytes));check(actual.musicMs==500);
  }
  rejects(make(join(body,new byte[]{0,(byte)0x90,62,100})));
  rejects(join(clean,new byte[]{0,(byte)0x90,62,100}));
  rejects(join(clean,new byte[]{'M','T','r','k',0,0,0,10,0,(byte)255,47,0}));
  byte[] tooLong=clean.clone(); tooLong[21]++;
  check(Arrays.equals(clean,YamahaPlaybackDuration.forMidi(tooLong).bytes));
  rejects(Arrays.copyOf(tooLong,tooLong.length-1));
  rejects(join(make(Arrays.copyOf(body,body.length-4)),new byte[]{0,26}));
  rejects(join(clean,join("<script language='foo'>".getBytes(StandardCharsets.US_ASCII),new byte[]{(byte)0x90})));
  System.out.println("PaddingTest PASS");
 }
}
