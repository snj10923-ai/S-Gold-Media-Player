package ru.m65.player.r53beta;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;

                                                                                             
final class MidiVibration {
    static final MidiVibration EMPTY = new MidiVibration(new long[0]);
    private static final int BANK_MSB=121, BANK_LSB=6, PROGRAM=124, TEMPO=256;
    private static final int MAX_FILE=16*1024*1024, MAX_EVENTS=250000, MAX_TRACKS=1024;
    private static final long MAX_TICK=1L<<40;
    private final long[] edgesUs;
    private MidiVibration(long[] edges){edgesUs=edges;}
    boolean hasEvents(){return edgesUs.length!=0;}
    long[] transitionsUs(){return edgesUs.clone();}
    boolean atFrame(long frame,int rate){
        if(frame<0||frame>Long.MAX_VALUE/1000000||rate<=0)return false;
        int p=Arrays.binarySearch(edgesUs,frame*1000000/rate);
        int last=p>=0?p:-p-2;
        return (last&1)==0;
    }
    private static void need(boolean b)throws IOException{if(!b)throw new IOException("invalid or oversized MIDI vibration data");}
    private static int u(byte[] b,int p){return b[p]&255;}
    private static int u16(byte[] b,int p){return (u(b,p)<<8)|u(b,p+1);}
    private static long u32(byte[] b,int p){return ((long)u16(b,p)<<16)|u16(b,p+2);}
    private static boolean id(byte[] b,int p,String id){
        if(p<0||p>b.length-4)return false;
        for(int i=0;i<4;i++)if(u(b,p+i)!=id.charAt(i))return false;
        return true;
    }
    private static boolean potential(byte[] b){
        boolean a=false,c=false;
        for(int i=0;i<b.length-1;i++){
            int x=u(b,i),y=u(b,i+1);
            a|=x==0&&y==BANK_MSB;
            c|=x==32&&y==BANK_LSB;
            if(a&&c)return true;
        }
        return false;
    }
    private static final class C {
        final byte[] b;final int end;int p;
        C(byte[] b,int p,int end){this.b=b;this.p=p;this.end=end;}
        int byteValue()throws IOException{need(p<end);return u(b,p++);}
        int data()throws IOException{int x=byteValue();need(x<128);return x;}
        int vlq()throws IOException{
            int v=0;
            for(int i=0;i<4;i++){
                int a=byteValue();v=(v<<7)|(a&127);
                if(a<128)return v;
            }
            throw new IOException("overlong MIDI delta");
        }
        void skip(int n)throws IOException{need(n>=0&&n<=end-p);p+=n;}
    }
    private static final class E {
        final long tick;final int status,a,b;
        E(long tick,int status,int a,int b){this.tick=tick;this.status=status;this.a=a;this.b=b;}
    }
    private static void add(ArrayList<E> es,E e)throws IOException{need(es.size()<MAX_EVENTS);es.add(e);}
    private static long track(byte[] b,int p,int end,ArrayList<E> es,int[] budget)throws IOException{
        C c=new C(b,p,end);long tick=0;int running=0,lyric=0,lastNote=0;
        while(c.p<c.end){
            need(++budget[0]<=MAX_EVENTS);
            tick+=c.vlq();need(tick<=MAX_TICK);
            int next=u(b,c.p<c.end?c.p:c.p-1);need(c.p<c.end);
            int s; boolean hadStatus=next>=128;
            if(hadStatus){s=c.byteValue();if(s<240)running=s;}
            else if(running!=0)s=running;
            else {need(MidiLyricCompatibility.canResume(b,c.p,c.end,lyric));s=running=lyric;}
            int kind=s&240;
            if(s==255){
                int previous=running;running=0;lyric=0;
                int type=c.byteValue(),n=c.vlq();need(n<=c.end-c.p);
                if(type==0x51){
                    need(n==3);int tempo=(u(b,c.p)<<16)|(u(b,c.p+1)<<8)|u(b,c.p+2);need(tempo>0);
                    add(es,new E(tick,TEMPO,tempo,0));
                }else if(type==5) lyric=MidiLyricCompatibility.afterLyric(previous,lastNote,n);
                else if(type==0x2f){need(n==0);return tick;}
                c.skip(n);
            } else if(s==240||s==247){running=lyric=0;c.skip(c.vlq());}
            else {
                need(s>=128&&s<240);lyric=0;
                int x=c.data(),y=(kind==192||kind==208)?0:c.data();
                if(kind==128||kind==144){lastNote=s;add(es,new E(tick,s,x,y));}
                else if(kind==192||(kind==176&&(x==0||x==32||x==120||x==123)))add(es,new E(tick,s,x,y));
            }
        }
        return tick;
    }
    static MidiVibration parse(byte[] b)throws IOException{
        if(b==null||b.length<14||b.length>MAX_FILE||!id(b,0,"MThd")||!potential(b))return EMPTY;
        long len=u32(b,4);need(len>=6&&len<=b.length-8);
        int format=u16(b,8),n=u16(b,10),div=u16(b,12);
        if(format>1)return EMPTY;                                        
        need(n>=1&&n<=MAX_TRACKS&&(format!=0||n==1)&&div!=0);
        ArrayList<E> es=new ArrayList<>();int[] budget={0};long endTick=0;
        int p=8+(int)len,tracks=0;
        while(p<=b.length-8 && tracks<n){
            long size=u32(b,p+4);need(size<=b.length-(p+8));int end=p+8+(int)size;
            if(id(b,p,"MTrk")){endTick=Math.max(endTick,track(b,p+8,end,es,budget));tracks++;}
            p=end;
        }
        need(tracks==n);
        if(es.isEmpty())return EMPTY;
        es.sort(Comparator.comparingLong(e->e.tick));                                  
        boolean smpte=(div&0x8000)!=0;
        long den=div,num=500000;
        if(smpte){
            int fps=-(byte)(div>>8),per=div&255;
            need((fps==24||fps==25||fps==29||fps==30)&&per>0);
            den=(fps==29?30000:fps)*(long)per;num=fps==29?1001000000:1000000;
        }
        int[] msb=new int[16],lsb=new int[16];
        boolean[] mapped=new boolean[16];
        int[][] active=new int[16][128];
        int total=0;long last=0,remainder=0,us=0;
        ArrayList<Long> edges=new ArrayList<>();
        for(int i=0;i<es.size();){
            long tick=es.get(i).tick;
            long inc=Math.addExact(Math.multiplyExact(tick-last,num),remainder);
            us=Math.addExact(us,inc/den);remainder=inc%den;last=tick;
            boolean before=total>0;
            do {
                E e=es.get(i++);
                int ch=e.status&15,k=e.status&240;
                if(e.status==TEMPO){if(!smpte)num=e.a;}
                else if(k==176){
                    if(e.a==0)msb[ch]=e.b;
                    else if(e.a==32)lsb[ch]=e.b;
                    else {
                        for(int v:active[ch])total-=v;
                        Arrays.fill(active[ch],0);
                    }
                } else if(k==192){
                    mapped[ch]=msb[ch]==BANK_MSB&&lsb[ch]==BANK_LSB&&e.a==PROGRAM;
                } else if(k==144&&e.b>0){
                    if(mapped[ch]){active[ch][e.a]++;total++;}
                } else if(active[ch][e.a]>0){active[ch][e.a]--;total--;}
            }while(i<es.size()&&es.get(i).tick==tick);
            if(before!=(total>0))edge(edges,us);
        }
        if(total>0&&endTick>=last){
            long inc=Math.addExact(Math.multiplyExact(endTick-last,num),remainder);
            edge(edges,Math.addExact(us,inc/den));
        }
        if(edges.isEmpty())return EMPTY;
        long[] out=new long[edges.size()];for(int i=0;i<out.length;i++)out[i]=edges.get(i);
        return new MidiVibration(out);
    }
    private static void edge(ArrayList<Long> edges,long us){
        int n=edges.size();
        if(n>0&&edges.get(n-1)==us)edges.remove(n-1);else edges.add(us);
    }
}
