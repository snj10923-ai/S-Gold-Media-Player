package ru.m65.player.r53beta;
import java.io.*;import java.util.concurrent.*;
final class DspSeekScopeTest {
 static byte[] fixture(byte[] sx, boolean later)throws Exception{
  var t=new ByteArrayOutputStream();
  if(later)t.write(new byte[]{0,(byte)0x90,60,85,96,(byte)0x80,60,0});
  t.write(0);t.write(0xf0);t.write(sx.length);t.write(sx);
  t.write(new byte[]{0,(byte)0xc0,5,96,(byte)0x90,62,90,96,(byte)0x80,62,0,96,(byte)0x90,65,90,96,(byte)0x80,65,0,0,(byte)0xff,0x2f,0});
  var out=new ByteArrayOutputStream(); var h=new DataOutputStream(out);
  h.writeInt(0x4d546864);h.writeInt(6);h.writeShort(0);h.writeShort(1);h.writeShort(96);
  h.writeInt(0x4d54726b);h.writeInt(t.size());t.writeTo(out);return out.toByteArray();
 }
 static void mustReject(MidiSeekSlice.Plan plan,int ms)throws Exception{
  try{plan.at(ms);throw new AssertionError("unexpected accepted seek");}catch(IOException expected){
   if(!expected.getMessage().contains("reconstruct"))throw expected;
  }
 }
 public static void main(String[] args)throws Exception{
  byte[] foreign={(byte)0x7d,0x30,1,2,(byte)0xf7};
  for(boolean later:new boolean[]{false,true}){
    byte[] f=fixture(foreign,later); int ms=later?1100:600;
    mustReject(MidiSeekSlice.prepare(f),ms);
    var result=MidiSeekSlice.prepareDsp(f).at(ms);
    if(!result.dspOnly||Math.abs(result.originMs-ms)>5)throw new AssertionError("DSP scope");
    byte[] universal={(byte)0x7f,0x7f,0x55,0x1,(byte)0xf7};
    mustReject(MidiSeekSlice.prepareDsp(fixture(universal,false)),600);
    ExecutorService ex=Executors.newSingleThreadExecutor();
    try{
      var planner=new MidiSeekPlanning(ex);
      var strict=planner.prime(f,false); var dsp=planner.prime(f,true);
      if(strict==dsp)throw new AssertionError("cached wrong route");
      if(!dsp.get().at(ms).dspOnly)throw new AssertionError("DSP plan");
      mustReject(planner.prime(f,false).get(),ms);planner.clear();
    } finally {ex.shutdownNow();}
  }
  System.out.println("DSP_SEEK_SCOPE_OK");
 }
}
