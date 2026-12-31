package ru.m65.player.r53beta;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
public class MidiSeekCompatibilityTest {
 static void yes(boolean v){if(!v)throw new AssertionError();}
 static void ev(ByteArrayOutputStream o,int n,int...b) {
  int k=21;
  while(k>0&&(n>>k)==0)k-=7;
  for(;k>0;k-=7)o.write((n>>k)|128);
  o.write(n&127);
  for(int x:b)o.write(x);
 }
 static byte[] midi(int division,ByteArrayOutputStream t)throws IOException {
  ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream d=new DataOutputStream(b);
  d.writeInt(0x4d546864);d.writeInt(6);d.writeShort(0);d.writeShort(1);d.writeShort(division);
  d.writeInt(0x4d54726b);d.writeInt(t.size());t.writeTo(b);return b.toByteArray();
 }
 static int division(byte[] b){return ((b[12]&255)<<8)|(b[13]&255);}
 static boolean has(byte[] b, byte... q){
  for(int i=0;i<=b.length-q.length;i++){
    int j=0;while(j<q.length&&b[i+j]==q[j])j++;if(j==q.length)return true;
  }
  return false;
 }
 public static void main(String[] a)throws Exception {
  Path output=Paths.get(a[0]);
  for(int fps:new int[]{24,25,29,30}){
   ByteArrayOutputStream t=new ByteArrayOutputStream();
   ev(t,0,255,81,3,3,13,64);                                         
   ev(t,0,192,0);ev(t,1800,144,60,100);ev(t,900,128,60,0);
   ev(t,4200,144,67,100);ev(t,900,128,67,0);ev(t,0,255,47,0);
   byte[] original=midi(((-fps&255)<<8)|100,t);
   MidiSeekSlice.Result slice=MidiSeekSlice.at(original,500);
   yes(Math.abs(slice.originMs-500)<=1);yes(division(slice.bytes)==100*(fps==29?30:fps));
   yes(!has(slice.bytes,(byte)255,(byte)81,(byte)3,(byte)3,(byte)13,(byte)64));
   Files.write(output.resolve("smpte-"+fps+".mid"),slice.bytes);
  }
  ByteArrayOutputStream t=new ByteArrayOutputStream();
  ev(t,0,176,0,121);ev(t,0,176,32,6);ev(t,0,192,124);ev(t,0,144,50,100);
  ev(t,1920,128,50,0);ev(t,240,145,62,90);ev(t,0,255,5,3,'L','a','!');
  ev(t,120,64,90);                                                                      
  ev(t,120,129,62,0);ev(t,0,129,64,0);ev(t,480,255,47,0);
  byte[] original=midi(480,t), frozen=original.clone();
  MidiSeekSlice.Result slice=MidiSeekSlice.at(original,1000);
  yes(Arrays.equals(original,frozen) && has(slice.bytes,(byte)255,(byte)5,(byte)3,(byte)'L',(byte)'a',(byte)'!'));
  yes(has(slice.bytes,(byte)145,(byte)64,(byte)90));
  MidiVibration vib=MidiVibration.parse(original);
  yes(vib.hasEvents() && vib.atFrame(32000,32000) && !vib.atFrame(66000,32000));
  yes(!MidiVibration.parse(slice.bytes).hasEvents());                                          
  Files.write(output.resolve("lyric-vibration.mid"),slice.bytes);
  System.out.println("SMPTE 24/25/29.97/30, karaoke running status and vibration spanning the cut: PASS");
 }
}
