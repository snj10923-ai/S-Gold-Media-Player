package ru.m65.player.r53beta;

import java.io.IOException;
import java.util.ArrayList;
import java.util.TreeMap;
import java.util.Map;

                                                                                              
final class SmafEffects {
    static final int VIB=1, LED=2, LED_TRACK=4;
    static final SmafEffects EMPTY=new SmafEffects(new long[0],new int[0]);
    final long[] frames; final int[] masks;
    final boolean hasLed;
    private SmafEffects(long[] f,int[] m){frames=f;masks=m;boolean led=false;for(int mask:m)led|=(mask&LED)!=0;hasLed=led;}
    int outputState(long frame){return at(frame)|(hasLed?LED_TRACK:0);}
                                                                                     
    static float backlightLevel(boolean enabled,int state){
        if(!enabled||(state&LED_TRACK)==0)return -1f;
        return (state&LED)!=0?1f:0.15f;
    }
    int at(long frame){int p=java.util.Arrays.binarySearch(frames,frame);if(p<0)p=-p-2;return p<0?0:masks[p];}
    long next(long frame){int p=java.util.Arrays.binarySearch(frames,frame);p=p<0?-p-1:p+1;return p<frames.length?frames[p]:Long.MAX_VALUE;}
    private static void require(boolean b)throws IOException{if(!b)throw new IOException("unsupported/truncated SMAF effect sequence");}
    private static int u(byte[] b,int p){return b[p]&255;}
    private static long size(byte[] b,int p){return (long)u(b,p)<<24|(long)u(b,p+1)<<16|(long)u(b,p+2)<<8|u(b,p+3);}
    private static boolean id(byte[] b,int p,String s){if(p<0||p+s.length()>b.length)return false;for(int i=0;i<s.length();i++)if(u(b,p+i)!=s.charAt(i))return false;return true;}
    private static int end(byte[] b,int p,int limit)throws IOException{require(p>=0&&p<=limit-8);long e=p+8L+size(b,p+4);require(e<=limit);return (int)e;}
    private static int tb(int x)throws IOException{switch(x){case 0:return 1;case 1:return 2;case 2:return 4;case 3:return 5;case 16:return 10;case 17:return 20;case 18:return 40;case 19:return 50;default:throw new IOException("reserved timebase");}}
    private static final class Cursor{final byte[] b;final int e;int p;Cursor(byte[] b,int p,int e){this.b=b;this.p=p;this.e=e;}int get()throws IOException{require(p<e);return u(b,p++);}void skip(long n)throws IOException{require(n>=0&&n<=e-p);p+=(int)n;}long vlq(boolean handy)throws IOException{int a=get();if(handy){if(a<128)return a;int z=get();require(z<128);return ((a&127)+1L)*128+z;}long v=a&127;for(int i=1;(a&128)!=0;i++){require(i<4);a=get();v=(v<<7)|(a&127);}return v;}}
    private static void edge(TreeMap<Long,int[]> t,long f,int mask,int d)throws IOException{require(f>=0&&f<=12800000&&t.size()<200000);int[] x=t.get(f);if(x==null){x=new int[2];t.put(f,x);}if((mask&VIB)!=0)x[0]+=d;if((mask&LED)!=0)x[1]+=d;}
    static SmafEffects parse(byte[] b)throws IOException{
        require(b!=null&&b.length>=10&&b.length<=16*1024*1024&&id(b,0,"MMMD"));int limit=end(b,0,b.length)-2;require(limit>=8);
        TreeMap<Long,int[]> changes=new TreeMap<>();
        for(int p=8;p<limit;){int e=end(b,p,limit);if(id(b,p,"MTR"))track(b,p+8,e,changes);p=e;}
        ArrayList<Long> f=new ArrayList<>();ArrayList<Integer> m=new ArrayList<>();int v=0,l=0,last=0;
        for(Map.Entry<Long,int[]> x:changes.entrySet()){v+=x.getValue()[0];l+=x.getValue()[1];int mask=(v>0?VIB:0)|(l>0?LED:0);if(mask!=last){f.add(x.getKey());m.add(mask);last=mask;}}
        long[] fs=new long[f.size()];int[] ms=new int[m.size()];for(int i=0;i<fs.length;i++){fs[i]=f.get(i);ms[i]=m.get(i);}return new SmafEffects(fs,ms);
    }
    private static void track(byte[] b,int p,int e,TreeMap<Long,int[]> all)throws IOException{
        require(p+4<=e);int fmt=u(b,p),seq=u(b,p+1);if(fmt!=0&&fmt!=1&&fmt!=2)return;boolean handy=fmt==0;int n=handy?4:16,header=handy?6:20;require(p+header<=e);
        int[] flags=new int[n];boolean any=false;for(int i=0;i<n;i++){int raw=handy?(u(b,p+4+i/2)>>(i%2==0?4:0))&15:u(b,p+4+i);flags[i]=handy?((raw&4)!=0?VIB:0):((raw&32)!=0?VIB:0)|((raw&16)!=0?LED:0);any|=flags[i]!=0;}if(!any||seq!=0)return;
        int d=tb(u(b,p+2)),g=tb(u(b,p+3));int sq=-1,se=-1;for(int q=p+header;q<e;){int z=end(b,q,e);if(id(b,q,"MspI"))return;                                                 
            if(id(b,q,"Mtsq")){require(sq<0);sq=q+8;se=z;}q=z;}if(sq<0)return;
        if(fmt==1){b=SmafHuffman.decode(b,sq,se);sq=0;se=b.length;}
        Cursor c=new Cursor(b,sq,se);long time=0;TreeMap<Long,int[]> local=new TreeMap<>();int count=0;
        while(c.p<c.e){require(++count<=200000);if(c.e-c.p>=4&&size(b,c.p)==0)break;time+=c.vlq(handy)*d*32L;require(time<=12800000);int st=c.get(),mask=0;long gate=0;
            if(handy){if(st==0){int ctl=c.get();if(ctl==0){require(c.get()==0);break;}if((ctl&0x30)==0x30)c.skip(1);}else if(st==255){int sub=c.get();if(sub==240)c.skip(c.get());else if(sub!=0)throw new IOException("unknown Handy system event");}else{mask=flags[st>>>6];gate=c.vlq(true);}}
            else {int kind=st&240;if(kind==128||kind==144){require(c.get()<128);if(kind==144)require(c.get()<128);mask=flags[st&15];gate=c.vlq(false);}else if(kind==160||kind==176||kind==224)c.skip(2);else if(kind==192||kind==208)c.skip(1);else if(st==240)c.skip(c.vlq(false));else if(st==255){int sub=c.get();if(sub==47){require(c.get()==0);break;}if(sub!=0)throw new IOException("unknown Mobile meta event");}else throw new IOException("unknown Mobile event");}
            if(mask!=0&&gate>0){edge(local,time,mask,1);edge(local,time+gate*g*32L,mask,-1);}}
                                                                                                          
        for(Map.Entry<Long,int[]> a:local.entrySet()){int[] x=all.get(a.getKey());if(x==null){require(all.size()<200000);x=new int[2];all.put(a.getKey(),x);}x[0]+=a.getValue()[0];x[1]+=a.getValue()[1];}
    }
}
