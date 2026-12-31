package ru.m65.player.r53beta;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;

                                                                                              
final class MidiSeekSlice {
    private static final long MAX_TICK = 0x0FFFFFFFL;
    private static final int MAX_EVENTS = 200000;
    private MidiSeekSlice() { }

    static final class Result {
        final byte[] bytes;
        final long originMs;
        final boolean dspOnly;
        Result(byte[] bytes, long originMs) { this(bytes,originMs,false); }
        Result(byte[] bytes,long originMs,boolean dspOnly) {
            this.bytes=bytes;this.originMs=originMs;this.dspOnly=dspOnly;
        }
    }
    private static final class Event {
        final long tick;
        final byte[] data;
        final int tempo;
        final boolean displayOnly;
        Event(long tick, byte[] data, int tempo) { this(tick,data,tempo,false); }
        Event(long tick, byte[] data, int tempo, boolean displayOnly) {
            this.tick=tick; this.data=data; this.tempo=tempo; this.displayOnly=displayOnly;
        }
    }
    private static final class Reader {
        final byte[] a;
        int pos, end;
        Reader(byte[] a) { this.a=a; end=a.length; }
        int u8() throws IOException {
            if(pos>=end) throw new IOException("truncated SMF");
            return a[pos++]&255;
        }
        int u16() throws IOException { return (u8()<<8)|u8(); }
        int u32() throws IOException { return (u16()<<16)|u16(); }
        int var() throws IOException {
            int v=0;
            for(int i=0;i<4;i++){int b=u8();v=(v<<7)|(b&127);if((b&128)==0)return v;}
            throw new IOException("malformed MIDI length");
        }
        int limit(int size) throws IOException {
            if(size<0 || size>end-pos) throw new IOException("invalid SMF chunk length");
            return pos+size;
        }
        int data() throws IOException {
            int v=u8();
            if(v>=128)throw new IOException("invalid MIDI data byte");
            return v;
        }
    }

    static Result at(byte[] original, long requestedMs) throws IOException {
        if(requestedMs<=0)return new Result(original,0);
        return prepare(original).at(requestedMs);
    }

    static byte[] forPlayback(byte[] original) throws IOException {
        byte[] sequence=unwrap(original);
        if(sequence.length<14 || !id(sequence,0,0x4D546864))return sequence;
        boolean normalize=sequence[8]==0 && sequence[9]==2 || (sequence[12]&128)!=0;
        return normalize?prepare(sequence).wholeSequence().bytes:sequence;
    }

    static Plan prepare(byte[] original) throws IOException {
        if(original==null || original.length>16*1024*1024)
            throw new IOException("MIDI exceeds seek bounds");
        original=unwrap(original);
        try { return prepareSmf(original); }
        catch (IOException first) {
            if(!"split or oversized MIDI SysEx".equals(first.getMessage()))throw first;
                                                                            
                                                                             
            byte[] repaired;
            try { repaired=YamahaPlaybackDuration.forMidi(original).bytes; }
            catch(IOException rejected) { throw first; }
            if(repaired==original)throw first;
            return prepareSmf(repaired);
        }
    }

                                                                         
                                                                        
                                                                   
                                                                              
                                                                      
    static Plan prepareDsp(byte[] original) throws IOException {
        Plan p=prepare(original);
        ArrayList<Event> events=new ArrayList<>(p.events.size());
        boolean changed=false;
        for(Event e:p.events){
            if(e.tempo<0 && e.data!=null && (e.data[0]&255)==0xf0){
                int pos=1;while((e.data[pos++]&128)!=0){}
                int maker=e.data[pos]&255;
                if(maker!=0x7e && maker!=0x7f){
                    e=new Event(e.tick,e.data,0,true);changed=true;
                }
            }
            events.add(e);
        }
        return changed ? new Plan(p.original,events,p.endTick,p.outputDivision,p.defaultTempo,true) : p;
    }
    private static Plan prepareSmf(byte[] original) throws IOException {
        return prepareSmf(original, false);
    }

    private static Plan prepareSmf(byte[] original, boolean requireEot) throws IOException {
        Reader r=new Reader(original);
        if(r.u32()!=0x4D546864)throw new IOException("not SMF");
        int header=r.limit(r.u32());
        if(header-r.pos<6)throw new IOException("short MIDI header");
        int kind=r.u16(), tracks=r.u16(), division=r.u16();
        if(kind>2 || tracks<1 || tracks>128 || division==0)
            throw new IOException("MIDI timing not supported for seek");
        final boolean smpte=(division&0x8000)!=0;
        final int fps=smpte?-(byte)(division>>>8):0, ticksPerFrame=division&255;
        if(smpte && (ticksPerFrame==0 || (fps!=24&&fps!=25&&fps!=29&&fps!=30)))
            throw new IOException("invalid SMPTE division");
                                                                               
                                                                                 
        final int outputDivision=smpte?(fps==29?30:fps)*ticksPerFrame:division;
        final int defaultTempo=smpte?(fps==29?1001000:1000000):500000;
        r.pos=header;
        ArrayList<Event> events=new ArrayList<>();
        long endTick=0;
        int seen=0;
        boolean finalTrackEot=false;
        final boolean sequential=kind==2;
        for(int t=0;t<tracks;t++){
            int chunk=r.u32(), declared=r.u32();
                                                                      
                                                                        
            boolean overReported=t==tracks-1 && chunk==0x4D54726B
                    && Integer.toUnsignedLong(declared)>r.end-r.pos;
            int end=overReported?r.end:r.limit(declared);
            boolean eot=false;
                                                                           
            if(chunk!=0x4D54726B){r.pos=end;t--;continue;}
            r.end=end;
            final long patternStart=sequential?endTick:0;
            long tick=patternStart;
            if(sequential && t>0){
                resetChannels(events,tick);
                events.add(new Event(tick,null,defaultTempo));
            }
            int running=0, lyric=0, lastNote=0;
            while(r.pos<r.end){
                if(++seen>MAX_EVENTS)throw new IOException("too many MIDI events");
                if((seen&511)==0 && Thread.currentThread().isInterrupted())
                    throw new java.io.InterruptedIOException("MIDI map cancelled");
                tick+=r.var();
                if(tick>MAX_TICK)throw new IOException("MIDI tick exceeds seek bounds");
                int status=r.u8();
                if(status<128){
                    r.pos--;
                    if(running==0){
                        if(!MidiLyricCompatibility.canResume(r.a,r.pos,r.end,lyric))
                            throw new IOException("invalid MIDI running status");
                        running=lyric;
                    }
                    status=running;
                }
                if(status==0xFF){
                    int previous=running;
                    running=0;lyric=0;
                    int type=r.u8(), length=r.var(), to=r.limit(length);
                    if(type==0x2F){
                        if(length!=0 || !endPadding(r.a,to,r.end))throw new IOException("invalid MIDI end");
                        eot=true;
                        break;
                    }
                    if(type==0x51){
                        if(length!=3)throw new IOException("invalid MIDI tempo");
                        int tempo=(r.u8()<<16)|(r.u8()<<8)|r.u8();
                        if(tempo==0)throw new IOException("zero MIDI tempo");
                        if(!smpte)events.add(new Event(tick,null,tempo));
                    }else if(type==1 || type==5 || type==6){
                        if(type==1)lyric=MidiLyricCompatibility.afterLegacyText(previous,r.a,r.pos,to);
                        if(type==5)lyric=MidiLyricCompatibility.afterLyric(previous,lastNote,length);
                        else if(type==6 && length>0 && ((previous&240)==128 || (previous&240)==144))
                            lyric=previous;
                        ByteArrayOutputStream message=new ByteArrayOutputStream();
                        message.write(0xFF);message.write(type);vlq(message,length);
                        message.write(r.a,r.pos,length);
                        events.add(new Event(tick,message.toByteArray(),0));
                    }
                    r.pos=to;
                }else if(status==0xF0 || status==0xF7){
                    int length=r.var(), to=r.limit(length);
                                                                            
                                                                               
                    if(status!=0xF0 || length<2 || length>65536 || (r.a[to-1]&255)!=0xF7)
                        throw new IOException("split or oversized MIDI SysEx");
                    boolean initialSetup=midiReset(r.a,r.pos,length) || replayableSetting(r.a,r.pos,length)
                            || (tick==patternStart && midiSetup(r.a,r.pos,length));
                    for(int k=r.pos;k<to-1;k++)
                        if((r.a[k]&128)!=0)throw new IOException("invalid Yamaha XG SysEx");
                    ByteArrayOutputStream message=new ByteArrayOutputStream(length+3);
                    message.write(status);
                    vlq(message,length);
                    message.write(r.a,r.pos,length);
                    boolean displayOnly=midiSoftDisplay(r.a,r.pos,length) || rolandNonSound(r.a,r.pos,length);
                    events.add(new Event(tick,message.toByteArray(),initialSetup||displayOnly?0:-1,displayOnly));
                    r.pos=to; running=lyric=0;
                }else if(status<0xF0){
                    running=status;lyric=0;
                    int type=status&0xF0;
                    if(type==0x80||type==0x90)lastNote=status;
                    byte first=(byte)r.data();
                    byte[] data=(type==0xC0||type==0xD0)?new byte[]{(byte)status,first}:
                            new byte[]{(byte)status,first,(byte)r.data()};
                    events.add(new Event(tick,data,0));
                }else throw new IOException("invalid SMF event");
            }
            finalTrackEot=eot;
            if((overReported||requireEot)&&!eot)throw new IOException("invalid SMF chunk length");
            endTick=Math.max(endTick,tick);
            r.end=original.length;r.pos=end;
        }
                                                                             
                                                                     
        while(!endPadding(r.a,r.pos,original.length) && !duplicateTail(r.a,r.pos)
                && !(finalTrackEot&&inertDownloadTrailer(r.a,r.pos))){
            if(original.length-r.pos<8)throw new IOException("data outside MIDI tracks");
            int chunk=r.u32(), end=r.limit(r.u32());
            if(chunk==0 || (chunk==0x4D54726B && !inertTrack(r.a,r.pos,end)))
                throw new IOException("data outside MIDI tracks");
            r.pos=end;
        }
        events.sort(Comparator.comparingLong(e->e.tick));                                                      
        return new Plan(original,events,endTick,outputDivision,defaultTempo);
    }

    private static final class TempoPoint {
        final long tick, units;
        final int tempo;
        TempoPoint(long tick,long units,int tempo) { this.tick=tick;this.units=units;this.tempo=tempo; }
    }

    static final class Plan {
        private final byte[] original;
        private final ArrayList<Event> events;
        private final ArrayList<TempoPoint> clock=new ArrayList<>();
        private final long endTick;
        private final int outputDivision,defaultTempo;
        private final long firstUnknownSysEx;

        private final boolean dspOnly;
        Plan(byte[] original,ArrayList<Event> events,long endTick,int outputDivision,int defaultTempo) {
            this(original,events,endTick,outputDivision,defaultTempo,false);
        }
        Plan(byte[] original,ArrayList<Event> events,long endTick,int outputDivision,int defaultTempo,boolean dspOnly) {
            this.dspOnly=dspOnly;
            this.original=original;this.events=events;this.endTick=endTick;
            this.outputDivision=outputDivision;this.defaultTempo=defaultTempo;
            long tick=0, units=0, unknown=Long.MAX_VALUE;
            int tempo=defaultTempo;
            clock.add(new TempoPoint(tick,units,tempo));
            for(Event e:events){
                if(e.tempo<0)unknown=Math.min(unknown,e.tick);
                if(e.tempo<=0)continue;
                units+=(e.tick-tick)*tempo;tick=e.tick;tempo=e.tempo;
                clock.add(new TempoPoint(tick,units,tempo));
            }
            firstUnknownSysEx=unknown;
        }
        Result wholeSequence()throws IOException {
            return render(0,0,1);
        }
        Result at(long requestedMs)throws IOException {
        if(requestedMs<=0)return new Result(original,0);
        if(requestedMs>24L*3600000)throw new IOException("MIDI seek outside bounds");
        long wanted=requestedMs*1000L*outputDivision;
        int lo=0,hi=clock.size();
        while(lo+1<hi){
            int mid=(lo+hi)>>>1;
            if(clock.get(mid).units<=wanted)lo=mid;else hi=mid;
        }
        TempoPoint point=clock.get(lo);
        long used=point.units,last=point.tick;
        int tempo=point.tempo;
        long tick=last+(wanted-used)/tempo;
        if(firstUnknownSysEx<tick)throw new IOException("cannot reconstruct prior MIDI SysEx");
        if(tick>=endTick)throw new IOException("no MIDI after seek point");
        long rounded=(used+(tick-last)*tempo+500L*outputDivision)/(1000L*outputDivision);
        int multiplier=1;
        if(Math.abs(rounded-requestedMs)>5) {
            int need=(int)Math.max(2L,(tempo+1000L*outputDivision-1)/(1000L*outputDivision));
            long safe=Math.min(32767/outputDivision,MAX_TICK/Math.max(1L,endTick));
            multiplier=(int)Math.max(1L,Math.min(Math.min(32,need),safe));
        }
        long scaledTick=last*multiplier+((wanted-used)*multiplier)/tempo;
        long msScale=1000L*outputDivision*multiplier;
        long originMs=(used*multiplier+(scaledTick-last*multiplier)*tempo+msScale/2)/msScale;
        return render(scaledTick,originMs,multiplier);
        }

        private Result render(long tick,long originMs,int multiplier)throws IOException {
        ByteArrayOutputStream track=new ByteArrayOutputStream();
        int initialTempo=defaultTempo;
        for(Event e:events){
            if(e.tick*multiplier>=tick)break;
            if(e.tempo>0){initialTempo=e.tempo;continue;}
            if(e.displayOnly)continue;
            if(e.tempo<0)throw new IOException("cannot reconstruct prior MIDI SysEx");
            int kindByte=e.data[0]&0xF0;
                                                                               
                                                                               
            if(kindByte>=0xB0 && (e.data[0]&255)!=0xFF){vlq(track,0);track.write(e.data);}
        }
        vlq(track,0); tempo(track,initialTempo);
        long now=tick;
        boolean anyNote=false;
        for(Event e:events){
            long eventTick=e.tick*multiplier;
            if(eventTick<tick)continue;
            vlq(track,eventTick-now);now=eventTick;
            if(e.tempo>0)tempo(track,e.tempo);
            else {
                if((e.data[0]&0xF0)==0x90&&e.data[2]!=0)anyNote=true;
                track.write(e.data);
            }
        }
        if(!anyNote)throw new IOException("no new MIDI notes after seek point");
        vlq(track,endTick*multiplier-now);track.write(new byte[]{(byte)255,47,0});
        ByteArrayOutputStream encoded=new ByteArrayOutputStream();
        DataOutputStream d=new DataOutputStream(encoded);
        d.writeInt(0x4D546864);d.writeInt(6);d.writeShort(0);
        d.writeShort(1);d.writeShort(outputDivision*multiplier);d.writeInt(0x4D54726B);d.writeInt(track.size());
        track.writeTo(encoded);
        return new Result(encoded.toByteArray(),originMs,dspOnly);
        }
    }
    private static void vlq(ByteArrayOutputStream out,long n)throws IOException{
        if(n<0||n>MAX_TICK)throw new IOException("invalid MIDI delta");
        int k=21;
        while(k>0&&(n>>k)==0)k-=7;
        for(;k>0;k-=7)out.write((int)(n>>k)|128);
        out.write((int)n&127);
    }
    private static void resetChannels(ArrayList<Event> events,long tick){
        for(int ch=0;ch<16;ch++){
            int cc=0xB0|ch;
            for(int controller:new int[]{120,121,123,0,32})
                events.add(new Event(tick,new byte[]{(byte)cc,(byte)controller,0},0));
            events.add(new Event(tick,new byte[]{(byte)(0xC0|ch),0},0));
            events.add(new Event(tick,new byte[]{(byte)(0xD0|ch),0},0));
            events.add(new Event(tick,new byte[]{(byte)(0xE0|ch),0,64},0));
        }
    }
    private static boolean endPadding(byte[] a,int p,int end){
        if(end-p>4096)return false;
        if(end-p>16){
            int pad=a[p]&255;
            if(pad!=0&&pad!=26)return false;
            while(p<end)if((a[p++]&255)!=pad)return false;
            return true;
        }
        while(p<end){
            if(end-p>=4 && a[p]==0 && (a[p+1]&255)==255 && a[p+2]==47 && a[p+3]==0){p+=4;continue;}
            if(a[p]!=0 && a[p]!=26)return false;
            p++;
        }
        return true;
    }
    private static boolean inertDownloadTrailer(byte[] bytes,int from) {
        int n=bytes.length-from;
        if(n<1||n>4096)return false;
        if(n<=4)return true;                                                      
        for(int i=from;i<bytes.length;i++){
            int b=bytes[i]&255;
            if((b<32&&b!=9&&b!=10&&b!=13)||b>126)return false;
        }
                                                                      
                                                                   
        String text=new String(bytes,from,n,java.nio.charset.StandardCharsets.US_ASCII)
                .trim().toLowerCase(java.util.Locale.ROOT);
        return text.isEmpty() || (text.startsWith("<script ")&&text.endsWith("</script>"))
                || (text.startsWith("<font ")&&text.contains("response object")
                    &&text.contains("error 'asp "));
    }
    private static boolean duplicateTail(byte[] b,int at){
        int n=b.length-at;
        if(n<4||n>128||at-n<14||!id(b,b.length-4,0x00FF2F00))return false;
        for(int i=0;i<n;i++)if(b[at+i]!=b[at-n+i])return false;
        return true;
    }
    private static boolean inertTrack(byte[] b,int p,int end){
        if(end-p>65536)return false;
        Reader r=new Reader(b);r.pos=p;r.end=end;
        try{
            while(r.pos<end){
                r.var();
                if(r.u8()!=255)return false;
                int type=r.u8(),n=r.var(),to=r.limit(n);
                if(type==47)return n==0&&endPadding(b,to,end);
                if(!((type>=1&&type<=9)||type==0x20||type==0x21))return false;
                r.pos=to;
            }
        }catch(IOException ignored){}
        return false;
    }
    private static boolean id(byte[] b,int p,int tag){
        return p>=0&&p<=b.length-4 && (b[p]&255)==(tag>>>24)
                && (b[p+1]&255)==((tag>>>16)&255) && (b[p+2]&255)==((tag>>>8)&255)
                && (b[p+3]&255)==(tag&255);
    }
    private static long unsigned32(byte[] b,int p,boolean little){
        long n=0;
        for(int i=0;i<4;i++)n=(n<<8)|(b[p+(little?3-i:i)]&255);
        return n;
    }
    private static byte[] unwrap(byte[] b)throws IOException{
        if(b==null)return b;
                                                                             
                                                                              
                                                                     
        if(b.length>=26&&b.length<=16*1024*1024&&id(b,0,0x00546864)
                && unsigned32(b,4,false)==6 && id(b,14,0x4D54726B)
                && id(b,b.length-4,0x00FF2F00)) {
            byte[] repaired=b.clone(); repaired[0]='M';
            try { prepareSmf(repaired,true); return repaired; }
            catch(IOException invalid) {
                if(invalid instanceof java.io.InterruptedIOException)throw invalid;
                return b;
            }
        }
        if(b.length>=12&&id(b,0,0x52494646)&&id(b,8,0x524D4944)){
            long end=8+unsigned32(b,4,true);
            if(end<12||end>b.length)throw new IOException("truncated RIFF MIDI");
            for(int p=12;p+8<=end;){
                long n=unsigned32(b,p+4,true); int start=p+8;
                if(n>end-start)throw new IOException("truncated RIFF MIDI chunk");
                if(id(b,p,0x64617461)&&n>=14&&id(b,start,0x4D546864))
                    return java.util.Arrays.copyOfRange(b,start,start+(int)n);
                long next=start+n+(n&1L); if(next>end)break;p=(int)next;
            }
            throw new IOException("RIFF MIDI has no SMF data");
        }
                                                                                
                                                                                
        if(b.length>=142 && b[0]==0 && (b[1]&255)>=1 && (b[1]&255)<=63
                && id(b,65,0x4D696469) && id(b,128,0x4D546864)){
            long n=unsigned32(b,83,false);
            if(n>=14&&n<=b.length-128)return java.util.Arrays.copyOfRange(b,128,128+(int)n);
            throw new IOException("truncated MacBinary MIDI data fork");
        }
        return b;
    }
                                                                           
                                                                             
    private static boolean midiSoftDisplay(byte[] a,int p,int n){
        if(n<6 || a[p]!=0 || a[p+1]!=0x20 || a[p+2]!=0x24 || a[p+3]!=0) return false;
        int kind=a[p+4]&255;
        return kind==8 || kind==3 || kind==0x44 ? n==6 : n>6&&(kind==1 || kind>=4&&kind<=7);
    }

    private static boolean replayableSetting(byte[] a,int p,int n){
        int maker=a[p]&255;
                                                                           
        if(maker==0x26 && n==6 && a[p+1]==0x7b && a[p+3]==0) {
            int command=a[p+2]&255,value=a[p+4]&255;
            if(command==0 || command==1)return value<=7 || value>=0x10&&value<=0x17;
            if(command==2 || command==3)return true;
        }
        if(maker==0x43 && n>=8 && (a[p+1]&0xF0)==0x10 && a[p+2]==0x4C) {
            int addr=a[p+3]&255;
            if(addr==0||addr==2||addr==3||addr==8||addr==0x30||addr==0x31)return true;                     
        }
        if(maker==0x7F && n==7 && a[p+2]==4 && a[p+3]==1)return true;                      
        if(maker==0x7F && n>=7 && ((n-5)&1)==0 && a[p+2]==11 && a[p+3]==1){
            for(int i=p+4;i<p+n-1;i+=2)if((a[i]&255)>15)return false;
            return true;                                                 
        }
        if(maker!=0x41 || n<10 || a[p+3]!=0x12)return false;
        int model=a[p+2]&255, adr=a[p+4]&255;
        if(model==0x16) return rolandLaSetup(a,p,n);
                                                                   
                                                                              
        int middle=a[p+5]&127, low=a[p+6]&127;
        int patchOffset=middle*128+low;
        boolean patchExtensionA=adr==0x48 && patchOffset+n-10<=0x26*128+0x0f;
                                                                            
        boolean drumSetup=(adr==0x49 || adr==0x59) && (a[p+1]&255)==0x10
                && patchOffset+n-10<=0x1f*128+0x0f;
        boolean patchExtensionB=adr==0x58 && (a[p+1]&255)==0x10
                && patchOffset+n-10<=0x26*128+0x0f;
        if(!((model==0x42&&(adr==0x40||adr==0x41||patchExtensionA||drumSetup||patchExtensionB))
                || (model==0x45&&adr==0x10)))return false;
        int sum=0;
        for(int i=p+4;i<p+n-1;i++)sum+=a[i]&127;
        return (sum&127)==0;                                                 
    }
                                                                          
                                                                       
                                                                                      
    private static boolean rolandLaSetup(byte[] a,int p,int n) {
        int device=a[p+1]&255; if(device>31)return false;
        int msb=a[p+4]&127, offset=(a[p+5]&127)*128+(a[p+6]&127);
        int size=n-9, end=offset+size;
        if(size<1)return false;
        boolean known=(device<16 && msb==0x00 && end<=16)
                      || (device<16 && msb==0x01 && end<=85*4)
                      || (device<16 && msb==0x02 && end<=246)
                      || (msb==0x04 && end<=8*246)
                      || (msb==0x05 && end<=128*8)
                      || (msb==0x03 && (end<=8*16 ||
                            offset>=0x90 && end<=0x90+85*4))
                      || (msb==0x10 && end<=0x17)
                      || (msb==0x50 && end<=6*21)
                      || (msb==0x52 && end<=0x11)
                      || (msb==0x7f && offset==0 && size==1 && a[p+7]==0);
        if(!known)return false;
        int sum=0;
        for(int i=p+4;i<p+n-1;i++)sum+=a[i]&127;
        return (sum&127)==0;
    }
                                                                       
                                                                           
    private static boolean rolandNonSound(byte[] a,int p,int n) {
        if(n<10 || (a[p]&255)!=0x41 || (a[p+1]&255)>31)return false;
        int model=a[p+2]&255,cmd=a[p+3]&255;
        int adr=a[p+4]&255, offset=(a[p+5]&127)*128+(a[p+6]&127);
        boolean lcd=model==0x16 && cmd==0x12 && adr==0x20 && offset+n-9<=20;
        boolean query=model==0x42 && cmd==0x11 && n==12 && (a[p+1]&255)==0x10
                && (adr==0x48||adr==0x49||adr==0x58||adr==0x59)
                && ((a[p+7]&127)!=0||(a[p+8]&127)!=0||(a[p+9]&127)!=0);
        if(!lcd&&!query)return false;
        int sum=0;
        for(int i=p+4;i<p+n-1;i++)sum+=a[i]&127;
        return (sum&127)==0;
    }
    private static boolean midiReset(byte[] a,int p,int n) {
        int maker=a[p]&255;
        if(n==8 && maker==0x43 && (a[p+1]&0xF0)==0x10 && a[p+2]==0x4C
                && a[p+3]==0 && a[p+4]==0 && a[p+5]==0x7E && a[p+6]==0) return true;
        if(n==5 && maker==0x7E && a[p+2]==9 && (a[p+3]==1||a[p+3]==2||a[p+3]==3)) return true;
        return n==10 && maker==0x41 && a[p+2]==0x42 && a[p+3]==0x12
                && a[p+4]==0x40 && a[p+5]==0 && a[p+6]==0x7F
                && a[p+7]==0 && a[p+8]==0x41;
    }
    private static boolean midiSetup(byte[] a,int p,int n) {
        int maker=a[p]&255;
        if(n>=8 && maker==0x43 && (a[p+1]&0xF0)==0x10 && (a[p+2]&255)==0x4C) return true;      
        if(n==5 && maker==0x7E && a[p+2]==9 && (a[p+3]==1||a[p+3]==2||a[p+3]==3)) return true;      
        return n==10 && maker==0x41 && a[p+2]==0x42 && a[p+3]==0x12
                && a[p+4]==0x40 && a[p+5]==0 && a[p+6]==0x7F
                && a[p+7]==0 && a[p+8]==0x41;            
    }
    private static void tempo(ByteArrayOutputStream out,int value)throws IOException{
        out.write(new byte[]{(byte)255,81,3,(byte)(value>>>16),(byte)(value>>>8),(byte)value});
    }
}
