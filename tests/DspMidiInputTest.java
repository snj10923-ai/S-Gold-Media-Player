package ru.m65.player.r53beta;
import java.io.*;
import java.util.Arrays;

public final class DspMidiInputTest {
    static byte[] smf(String... tracks) throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        DataOutputStream d=new DataOutputStream(out);
        d.writeBytes("MThd");d.writeInt(6);d.writeShort(1);d.writeShort(tracks.length);d.writeShort(96);
        for(String t: tracks) {
            d.writeBytes("MTrk");d.writeInt(t.length()/2+4);
            for(int i=0;i<t.length();i+=2)d.writeByte(Integer.parseInt(t.substring(i,i+2),16));
            d.writeInt(0x00ff2f00);
        }
        return out.toByteArray();
    }
    static void same(byte[] b) {
        byte[] copy=b.clone();
        if (DspMidiInput.skipEmptyInitialPorts(b)!=b || !Arrays.equals(copy,b)) throw new AssertionError();
    }
    public static void main(String[] args) throws Exception {
        String empty="00ff2100", port="00ff210101", note="00903c6060803c00";
        for (String event:new String[]{"00ff210100",port,"00ff21017f","00ff21020102",
                "00ff010400ff2100","00ff7f0400ff2100","00f00500ff2100f7",
                "01ff2100",port+empty,"00ff218000","00ff2000"}) same(smf(event+note));
        byte[] a=smf(empty+port+note,port+note,empty+note), copy=a.clone();
        byte[] expected=smf("00ff0100"+port+note,port+note,"00ff0100"+note);
        byte[] b=DspMidiInput.skipEmptyInitialPorts(a);
        if (!Arrays.equals(b,expected)||!Arrays.equals(a,copy))throw new AssertionError();
        same(b);
        for(int i=0;i<a.length;i++)same(Arrays.copyOf(a,i));
        same(Arrays.copyOf(a,a.length+1));
        a[18]=(byte)0xff;same(a);
        System.out.println("PASS empty ports, mixed ports, nested bytes, malformed boundaries, immutability");
    }
}
