package ru.m65.player.r53beta;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;

                                                                                     
                                                                                                         
final class MmfCommandTail {
    private static final long MIN_DECLARED_TICKS = 100000;          
    private static final long MIN_EXCESS_TICKS = 30000;         
    private static final long RELEASE_TICKS = 550;                                                          
    private static final int CAP = 16 * 1024 * 1024;

    private MmfCommandTail() {}

    static final class Plan {
        final byte[] bytes;
        final int durationMs;
        Plan(byte[] bytes,int durationMs){this.bytes=bytes;this.durationMs=durationMs;}
    }

    static Plan analyze(byte[] input) {
        byte[] b=input;
        if (b != null && b.length >= 11 && b.length <= CAP && id(b,0,"MMMD")) {
            long declared=8+be(b,4);
            if (declared>=10 && (declared==b.length-1 && b[b.length-1]==0
                    || declared==b.length-2 && b[b.length-2]==0x1d && (b[b.length-1]&255)==0x0f))
                b=java.util.Arrays.copyOf(b,(int)declared);
        }
        try {
            if (b == null || b.length < 10 || b.length > CAP || !id(b,0,"MMMD")
                    || be(b,4) + 8 != b.length)
                return null;
            ArrayList<Track> tracks = new ArrayList<>();
            long oldEnd=-1, newEnd=0;
            int bits=0; boolean cnti=false;
            for (int p=8;p<b.length-2;) {
                int e=chunk(b,p,b.length-2);
                if (id(b,p,"CNTI") && !cnti) cnti=true;
                else {
                    if (!id(b,p,"MTR") || e-p<14 || tracks.size()>=4) return null;
                    int number=b[p+3]&255;
                    if (number>4 || (bits&(1<<number))!=0 || b[p+8]!=0 || b[p+9]!=0
                            || b[p+10]!=2 || b[p+11]!=2) return null;
                    bits|=1<<number;
                    int seq=-1, seqEnd=0; boolean setup=false;
                    for (int q=p+14;q<e;) {
                        int qe=chunk(b,q,e);
                        if (id(b,q,"Mtsq") && seq<0) {seq=q;seqEnd=qe;}
                        else if (id(b,q,"Mtsu") && !setup) setup=true;
                        else return null;
                        q=qe;
                    }
                    if (seq<0) return null;
                    Track t=inspect(b,p,e,seq,seqEnd);
                    if (oldEnd<0) oldEnd=t.endTime;
                    if (oldEnd!=t.endTime) return null;
                    newEnd=Math.max(newEnd, Math.max(t.lastEvent,t.lastGate));
                    tracks.add(t);
                }
                p=e;
            }
            if (!cnti || tracks.isEmpty() || oldEnd<=MIN_DECLARED_TICKS) return null;
            newEnd+=RELEASE_TICKS;
            if (oldEnd-newEnd<MIN_EXCESS_TICKS) return null;
            if (crc(b,b.length-2) != ((b[b.length-2]&255)<<8|(b[b.length-1]&255))) return null;
            ByteArrayOutputStream body = new ByteArrayOutputStream(b.length);
            int next=0;
            for (int p=8;p<b.length-2;) {
                int e=chunk(b,p,b.length-2);
                if (id(b,p,"CNTI")) body.write(b,p,e-p);
                else {
                    Track t=tracks.get(next++);
                    if (p!=t.start || e!=t.end) return null;
                    ByteArrayOutputStream seqOut=new ByteArrayOutputStream(t.seqEnd-t.seq);
                    seqOut.write(b,t.seq+8,t.cut-(t.seq+8));
                    long wait=newEnd-t.lastEvent;
                    while (wait>0) {
                        int k=(int)Math.min(wait,16511);
                        if (k<128) seqOut.write(k);
                        else {seqOut.write(127+(k>>>7));seqOut.write(k&127);}
                        seqOut.write(255);seqOut.write(0);wait-=k;
                    }
                    for (int i=0;i<4;i++) seqOut.write(0);
                    byte[] sequence=seqOut.toByteArray();
                    body.write(b,p,4);
                    put32(body,(t.seq-(p+8))+8+sequence.length+(e-t.seqEnd));
                    body.write(b,p+8,t.seq-(p+8));
                    body.write(b,t.seq,4);put32(body,sequence.length);
                    body.write(sequence,0,sequence.length);
                    body.write(b,t.seqEnd,e-t.seqEnd);
                }
                p=e;
            }
            byte[] chunks=body.toByteArray();
            ByteArrayOutputStream full=new ByteArrayOutputStream(chunks.length+10);
            full.write(b,0,4);put32(full,chunks.length+2);full.write(chunks,0,chunks.length);
            byte[] data=full.toByteArray();int c=crc(data,data.length);
            full.write(c>>>8);full.write(c&255);return new Plan(full.toByteArray(),(int)(newEnd*4));
        } catch (IOException e) {
            return null;
        }
    }

    private static final class Track {
        int start,end,seq,seqEnd,cut;
        long endTime,lastEvent,lastGate;
    }
    private static Track inspect(byte[] b,int at,int end,int seq,int seqEnd)throws IOException {
        Track t=new Track();t.start=at;t.end=end;t.seq=seq;t.seqEnd=seqEnd;
        Cursor c=new Cursor(b,seq+8,seqEnd);
        long now=0;int notes=0, events=0;
        while (c.p<c.end && ++events<=200000) {
            now+=c.var();
            int x=c.read();
            if (x==255) {
                int type=c.read();
                if (type==0) continue;
                if (type!=240) throw new IOException();
                int size=c.read();
                if (size==0 || size>c.end-c.p || (b[c.p+size-1]&255)!=247) throw new IOException();
                c.p+=size;
            } else if (x==0) {
                int ctl=c.read();
                if (ctl==0) {
                    if (c.read()!=0 || c.p!=c.end || notes==0) throw new IOException();
                    t.endTime=now;return t;
                }
                if ((ctl&48)==48) c.read();
            } else {
                int gate=c.var();
                if (gate>0) {notes++;t.lastGate=Math.max(t.lastGate,now+gate);}
            }
            t.lastEvent=now;t.cut=c.p;
        }
        throw new IOException();
    }
    private static final class Cursor {
        final byte[] b;final int end;int p;
        Cursor(byte[] b,int st,int end){this.b=b;this.p=st;this.end=end;}
        int read()throws IOException{if(p>=end)throw new IOException();return b[p++]&255;}
        int var()throws IOException{
            int a=read();if(a<128)return a;int x=read();
            if(x>=128)throw new IOException();return ((a&127)+1)*128+x;
        }
    }
    private static boolean id(byte[] b,int p,String s) {
        if(p<0||p+s.length()>b.length)return false;
        for(int i=0;i<s.length();i++)if(b[p+i]!=(byte)s.charAt(i))return false;
        return true;
    }
    private static long be(byte[] b,int p){
        return ((long)(b[p]&255)<<24)|((long)(b[p+1]&255)<<16)|((b[p+2]&255)<<8)|(b[p+3]&255);
    }
    private static int chunk(byte[] b,int p,int limit)throws IOException{
        if(p<0||p>limit-8)throw new IOException();long e=p+8L+be(b,p+4);
        if(e>limit)throw new IOException();return (int)e;
    }
    private static void put32(ByteArrayOutputStream o,int v){o.write(v>>>24);o.write(v>>>16);o.write(v>>>8);o.write(v);}
    private static int crc(byte[] b,int end){
        int z=65535;
        for(int i=0;i<end;i++){z^=(b[i]&255)<<8;for(int k=0;k<8;k++)z=(z&32768)!=0?(z<<1)^0x1021:z<<1;}
        return (z^65535)&65535;
    }
}
