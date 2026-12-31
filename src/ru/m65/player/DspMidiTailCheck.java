package ru.m65.player.r53beta;

import java.io.IOException;
import java.util.Arrays;

                                                                                                
final class DspMidiTailCheck {
    private int header, conductorEnd, priorMetaKind=-1, prevTempoAt=-1, eventCount;
    private long tempoTick=-1, beforeTempoTick, eotTick, musicEnd;
    long lastWire, lastWireUsUnits=-1;
    private boolean sawNote, verified;
    private final int[] notes=new int[16*128];
    private final boolean[] pedal=new boolean[16];

    private static void reject() throws IOException { throw new IOException("unverified MIDI tail"); }
    void startTrack(int track,int at,int end) {
        if(track==1){header=at;conductorEnd=end;}
        Arrays.fill(notes,0);Arrays.fill(pedal,false);
    }
    void meta(int track,long tick,long priorTick,int deltaAt,int kind,int len)throws IOException {
                                                                                                     
        if (kind!=0x2f && kind!=0x51 && kind!=0x58 && kind!=0x59 && kind!=0x03)
            reject();
        if(track!=1)return;
        if(++eventCount>64)reject();
        if(kind==0x51 && len==3){
            tempoTick=tick;beforeTempoTick=priorTick;prevTempoAt=deltaAt;
        }else if(kind==0x2f && len==0){
            if(priorMetaKind!=0x51||tick!=tempoTick||prevTempoAt<0)reject();
            eotTick=tick;
        }
        priorMetaKind=kind;
    }
    void channel(int track,long tick,int status,int d1,int d2)throws IOException {
        if(track==1)reject();
        lastWire=Math.max(lastWire,tick);
        int ch=status&15, command=status&240, i=ch*128+d1;
        switch(command) {
            case 0x90:
                if(d2!=0){sawNote=true;notes[i]++;break;}
                               
            case 0x80:
                if(notes[i]<=0)reject();
                notes[i]--;break;
            case 0xb0:
                if(d1==64) {pedal[ch]=d2>=64;break;}
                                                                                       
                if(d1!=1 && d1!=7 && d1!=10 && d1!=11)reject();
                break;
            case 0xc0: case 0xe0: break;
            default: reject();
        }
    }
    void endTrack(int track,long tick)throws IOException {
        if(track==1)return;
        for(int n:notes)if(n!=0)reject();
        for(boolean down:pedal)if(down)reject();
        musicEnd=Math.max(musicEnd,tick);
    }
    void validateTime(long boundary,long timeUnits,int ppqn)throws IOException {
                                                                              
        if (!sawNote || prevTempoAt<header+8 || musicEnd!=boundary || beforeTempoTick>musicEnd ||
                eotTick<=musicEnd || lastWireUsUnits<0 ||
                timeUnits-lastWireUsUnits<3000000L*ppqn) reject();
        verified=true;
    }
    byte[] rewrite(byte[] original)throws IOException {
        long delta=musicEnd-beforeTempoTick;
        if(!verified || delta<0 || delta>0x0fffffffL)reject();
        int v=(int)delta, len=1;
        for(int x=v>>>7;x!=0;x>>>=7)len++;
        byte[] replacement=new byte[len+3];
        for(int i=len-1;i>=0;i--){replacement[i]=(byte)((v&127)|(i==len-1?0:128));v>>>=7;}
        replacement[len]=(byte)255;replacement[len+1]=47;
        byte[] out=new byte[prevTempoAt+replacement.length+original.length-conductorEnd];
        System.arraycopy(original,0,out,0,prevTempoAt);
        System.arraycopy(replacement,0,out,prevTempoAt,replacement.length);
        System.arraycopy(original,conductorEnd,out,prevTempoAt+replacement.length,original.length-conductorEnd);
        int n=prevTempoAt-header-8+replacement.length;
        for(int i=0;i<4;i++)out[header+4+i]=(byte)(n>>>(24-8*i));
        return out;
    }
}
