package ru.m65.player.r53beta;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

public final class MidiSeekType2Test {
    static void yes(boolean ok){if(!ok)throw new AssertionError();}
    static void e(ByteArrayOutputStream b,int n,int... bytes){
        int k=21;
        while(k>0&&(n>>k)==0)k-=7;
        for(;k>0;k-=7)b.write((n>>k)|128);
        b.write(n&127);
        for(int v:bytes)b.write(v);
    }
    static byte[] midi(int format,ByteArrayOutputStream... tracks)throws IOException{
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        DataOutputStream d=new DataOutputStream(data);
        d.writeInt(0x4D546864);d.writeInt(6);d.writeShort(format);d.writeShort(tracks.length);d.writeShort(480);
        for(ByteArrayOutputStream t:tracks){d.writeInt(0x4D54726B);d.writeInt(t.size());t.writeTo(d);}
        return data.toByteArray();
    }
    static boolean contains(byte[] b,int...q){
        for(int i=0;i<=b.length-q.length;i++){
            int j=0;while(j<q.length&&(b[i+j]&255)==q[j])j++;
            if(j==q.length)return true;
        }
        return false;
    }
    public static void main(String[] args)throws Exception{
        Path output=Paths.get(args[0]);
        ByteArrayOutputStream p1=new ByteArrayOutputStream(),p2=new ByteArrayOutputStream();
        e(p1,0,192,40);e(p1,0,176,64,127);e(p1,0,144,60,100);
        e(p1,480,128,60,0);e(p1,480,255,47,0);                            
        e(p2,0,255,81,3,11,113,176);                           
        e(p2,240,144,67,100);e(p2,160,128,67,0);e(p2,320,144,72,100);
        e(p2,160,128,72,0);e(p2,80,255,47,0);
        byte[] original=midi(2,p1,p2), safe=original.clone(), full=MidiSeekSlice.forPlayback(original);
        yes(Arrays.equals(original,safe)&&original[9]==2&&full[9]==0);
        yes(contains(full,176,121,0,0,176,123,0));
        MidiSeekSlice.Plan plan=MidiSeekSlice.prepare(full);
        MidiSeekSlice.Result second=plan.at(1150), back=plan.at(125);
        yes(second.originMs==1150 && back.originMs==125);
        yes(contains(second.bytes,144,67,100)&&!contains(second.bytes,144,60,100));
        yes(Arrays.equals(second.bytes,plan.at(1150).bytes));
        Files.write(output.resolve("full.mid"),full);Files.write(output.resolve("forward1.mid"),second.bytes);
        Files.write(output.resolve("forward2.mid"),back.bytes);Files.write(output.resolve("backward.mid"),plan.at(1150).bytes);
        ByteArrayOutputStream sysex=new ByteArrayOutputStream();
        e(sysex,0,144,60,80);e(sysex,120,128,60,0);
        e(sysex,120,240,5,126,127,9,1,247);                                               
        e(sysex,240,144,65,80);e(sysex,120,128,65,0);
        e(sysex,120,240,3,125,1,247);                                               
        e(sysex,240,144,67,80);e(sysex,120,128,67,0);e(sysex,0,255,47,0);
        MidiSeekSlice.Plan withSysex=MidiSeekSlice.prepare(midi(0,sysex));
        byte[] fun=withSysex.at(300).bytes;
        yes(contains(fun,240,5,126,127,9,1,247)&&contains(fun,240,3,125,1,247));
        try {withSysex.at(800);throw new AssertionError();}catch(IOException expected){
            yes(expected.getMessage().contains("prior MIDI SysEx"));
        }
        System.out.println("Sequential type 2, safe reset before cut, unknown future SysEx and rejected unknown prior SysEx: PASS");
    }
}
