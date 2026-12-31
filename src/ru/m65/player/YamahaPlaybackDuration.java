package ru.m65.player.r53beta;

import java.io.IOException;

                                                                                             
final class YamahaPlaybackDuration {
    static final int RATE = 32000;
    static final int BLOCK_FRAMES = 640;
    static final int MAX_BLOCKS = 20000;
    static final int MA5_PLAYBACK_MAX_BLOCKS = 45000;                               
    private static final long SCORE_TAIL_MS = 120;
    private static final long AUDIO_TAIL_MS = 1250;
    private static final int[] CRC16 = crcTable();

    private YamahaPlaybackDuration() { }

    static int blocks(byte[] file) throws IOException {
        return blocks(file, MAX_BLOCKS);
    }

    private static int blocks(byte[] file, int maximum) throws IOException {
        return blocks(file,maximum,true);
    }
    private static int blocks(byte[] file,int maximum,boolean allowOldTailRule) throws IOException {
        if (file == null || file.length < 10 || !fourcc(file, 0, "MMMD"))
            throw new IOException("not an MMFD file");
        long rootSize = u32be(file, 4);
        long rootEndLong = 8L + rootSize;
        if (rootEndLong > file.length || rootEndLong < 10) throw new IOException("invalid MMMD length");
        int rootEnd = (int) rootEndLong - 2;            
        int pos = 8;
        long durationMs = 0;
        boolean foundTrack = false;
        Chunk soleTrack=null; int trackCount=0;
        boolean independentDisplay=false;
        while (pos < rootEnd) {
            Chunk top = chunk(file, pos, rootEnd);
            if (isTrack(file, top.header, "MTR") || isTrack(file, top.header, "ATR")) {
                foundTrack = true; soleTrack=top; trackCount++;
                long trackMs = parseTrack(file, top);
                if (trackMs > durationMs) durationMs = trackMs;
            }
            if(isTrack(file,top.header,"GTR")) independentDisplay=true;
            pos = top.end;
        }
        if (pos != rootEnd || !foundTrack || durationMs <= 0) throw new IOException("MMFD has no timed Yamaha track");
        long reserve=SCORE_TAIL_MS;
        if(allowOldTailRule && trackCount==1 && !independentDisplay && rootEnd==file.length-2) {
            long[] simpler = boundedEnd(file, soleTrack);
            if(simpler!=null && simpler[0]+simpler[1]<durationMs+reserve) {
                durationMs=simpler[0]; reserve=simpler[1];
            }
        }
        long blocks = ((durationMs + reserve) * RATE + 1000L * BLOCK_FRAMES - 1)
                / (1000L * BLOCK_FRAMES);
        if (blocks < 1 || blocks > maximum) throw new IOException("SMAF duration exceeds worker bound");
        return (int) blocks;
    }

                                                                                                     
    private static long[] boundedEnd(byte[] b,Chunk t) {
        try {
            if(fourcc(b,t.header,"ATR\0") && t.size>=6 &&
                b[t.start]==0 && b[t.start+1]==0 && b[t.start+2]==0x11 &&
                b[t.start+3]==0 && b[t.start+4]==2 && b[t.start+5]==2) {
                Chunk sq=chunk(b,t.start+6,t.end);
                if(!fourcc(b,sq.header,"Atsq") || sq.end==t.end)return null;
                long[] waves = new long[64];
                for(int p=sq.end;p<t.end;) {
                    Chunk wave=chunk(b,p,t.end); p=wave.end;
                    if(!isWaveChunk(b,wave.header,"Awa") || wave.size==0)return null;
                    int id=b[wave.header+3]&255;
                    if(id<=0 || id>=63 || waves[id]!=0)return null;
                    waves[id]=(wave.size+3L)/4;                           
                }
                int p=sq.start;
                                                                                       
                                                                                     
                if(sq.end-p>=4 && b[p]==0 && b[p+1]==0 && b[p+2]==0x37 && b[p+3]>=0)p+=4;
                long timer=0, lastSound=0;
                int triggers=0;
                while(p<sq.end) {
                    Var delta=readHandyTime(b,p,sq.end); p=delta.next;
                    timer=checkedAdd(timer,Math.multiplyExact(delta.value,4L));
                    if(p>=sq.end)return null;
                    int event=b[p++]&255;
                    if(event==255) {
                        if(triggers==0 || p>=sq.end || b[p++]!=0 || timer<lastSound)return null;
                        while(p<sq.end) if(b[p++]!=0)return null;
                        return new long[]{lastSound,60};
                    }
                    if(event<=0 || event>=63 || waves[event]==0)return null;
                    Var gate=readHandyTime(b,p,sq.end); p=gate.next;
                    if(Math.multiplyExact(gate.value,4L)+4<waves[event])return null;
                    lastSound=Math.max(lastSound,checkedAdd(timer,waves[event]));
                    triggers++;
                }
                return null;
            }
            if(!isTrack(b,t.header,"MTR") || t.size<20 || b[t.start]!=2 ||
                b[t.start+1]!=0 || b[t.start+2]!=2 || b[t.start+3]!=2)return null;
            Chunk sq=null, info=null;
            for(int p=t.start+20;p<t.end;) {
                Chunk c=chunk(b,p,t.end); p=c.end;
                if(fourcc(b,c.header,"Mtsq")) {if(sq!=null)return null;sq=c;}
                else if(fourcc(b,c.header,"MspI")) {if(info!=null)return null;info=c;}
                else if(!fourcc(b,c.header,"Mtsu")&&!fourcc(b,c.header,"Mtsp")) return null;
            }
            if(sq==null || info==null || info.size<16)return null;
            int p=info.start;
            if(!(b[p]=='s'&&b[p+1]=='t'&&b[p+2]==':') || b[p+7]!=',' || !(b[p+8]=='s'&&b[p+9]=='p'&&b[p+10]==':') || b[p+15]!=',')return null;
            long st=u32be(b,p+3), sp=u32be(b,p+11);
            if(st>=sp || sp>=sq.size)return null;
                                                                                              
            for(p+=16;p<info.end;p+=12) {
                if(info.end-p<12||b[p]!='P'||b[p+2]!=':'||b[p+11]!=',')return null;
            }
            long start=-1,stop=-1,tick=0,last=0;
            boolean voiced=false;
            p=sq.start;
            while(p<sq.end) {
                int offset=p-sq.start;
                if(offset>sp)break;
                                                                             
                                                                   
                if(offset==st)start=tick;
                Var delta=readVlq(b,p,sq.end);p=delta.next;
                tick=checkedAdd(tick,delta.value);
                if(offset==sp){stop=tick;break;}
                if(p>=sq.end)return null;
                int status=b[p++]&255, kind=status&240;
                if(kind==128||kind==144) {
                    int data=kind==144?2:1;
                    p=skip(b,p,data,sq.end);
                    Var g=readVlq(b,p,sq.end);p=g.next;
                    if(offset>=st){last=Math.max(last,checkedAdd(tick,g.value));voiced=true;}
                } else if(kind==160||kind==176||kind==224) {
                    if(offset>=st && kind==176 && p<sq.end && (b[p]&255)==64)return null;
                    p=skip(b,p,2,sq.end);
                } else if(kind==192||kind==208)p=skip(b,p,1,sq.end);
                else if(status==0xf0){
                    if(offset>=st)return null;
                    Var length=readVlq(b,p,sq.end);p=length.next;
                    if(length.value>Integer.MAX_VALUE)return null;
                    p=skip(b,p,(int)length.value,sq.end);
                } else if(status==255 && p<sq.end && b[p]==0)p++;
                else return null;
            }
            if(!voiced||start<0||stop<=start)return null;
            return new long[]{Math.multiplyExact(Math.max(last,stop)-start,4),SCORE_TAIL_MS};
        } catch(IOException | ArithmeticException e) {
            return null;
        }
    }

    static final class PlaybackInput {
        final byte[] bytes;
        final int blocks;
        final boolean omittedSamples;
        final boolean correctedCrc;
        PlaybackInput(byte[] bytes, int blocks, boolean omittedSamples, boolean correctedCrc) {
            this.bytes = bytes; this.blocks = blocks; this.omittedSamples = omittedSamples;
            this.correctedCrc = correctedCrc;
        }
    }

                                                                                                      
    static PlaybackInput forPlayback(byte[] file) throws IOException {
        return forPlayback(file, MAX_BLOCKS);
    }
    static PlaybackInput forMa5Playback(byte[] file) throws IOException {
        return forPlayback(file, MA5_PLAYBACK_MAX_BLOCKS);
    }
                                                                    
    static boolean hasOldTailRule(byte[] file) {
        try {
            int end=exactRootPayloadEnd(file);
            Chunk track=null;
            for(int p=8;p<end;) {
                Chunk c=chunk(file,p,end);
                if(isTrack(file,p,"GTR"))return false;
                if(isTrack(file,p,"MTR")||isTrack(file,p,"ATR")) {
                    if(track!=null)return false;
                    track=c;
                }
                p=c.end;
            }
            if(track==null)return false;
            long[] bound=boundedEnd(file,track);
            return bound!=null && bound[0]+bound[1]<parseTrack(file,track)+SCORE_TAIL_MS;
        }catch(IOException|ArithmeticException invalid){return false;}
    }

                                                                                              
    static PlaybackInput forMa5CommandTail(MmfCommandTail.Plan plan) throws IOException {
        byte[] file=plan.bytes;
        return new PlaybackInput(file,blocks(file,MA5_PLAYBACK_MAX_BLOCKS,false),false,false);
    }
    private static PlaybackInput forPlayback(byte[] file, int maximum) throws IOException {
        final int count;
        try {
            count = blocks(file, maximum);
        } catch (IOException original) {
            final int end = exactRootPayloadEnd(file);
            if (end < 0 || !hasCrc(file, crc(file, end))) throw original;
            Chunk orphan = null;
            boolean timedScore = false;
            for (int p = 8; p < end; ) {
                Chunk t = chunk(file, p, end);
                if (isTrack(file, p, "MTR")) timedScore |= parseTrack(file, t) > 0;
                if (fourcc(file, p, "ATR\0") && t.size >= 14
                        && file[t.start] == 0 && file[t.start + 1] == 0
                        && file[t.start + 2] == 0x10 && file[t.start + 3] == 0) {
                    Chunk q = chunk(file, t.start + 6, t.end);
                    if (q.end == t.end && fourcc(file, q.header, "Atsq")) {
                        int[] waves = {0};
                        parseAudioSequence(file, q, timebaseMs(file[t.start + 4] & 255),
                                timebaseMs(file[t.start + 5] & 255), waves);
                        if (waves[0] > 0) {
                            if (orphan != null) throw original;
                            orphan = t;
                        }
                    }
                }
                p = t.end;
            }
            if (orphan == null || !timedScore) throw original;
            byte[] copy = new byte[file.length - (orphan.end - orphan.header)];
            System.arraycopy(file, 0, copy, 0, orphan.header);
            System.arraycopy(file, orphan.end, copy, orphan.header, file.length - orphan.end);
            int size = copy.length - 8;
            for (int i = 0; i < 4; i++) copy[4+i] = (byte)(size >>> (24 - 8*i));
            storeCrc(copy, crc(copy, copy.length - 2));
            return new PlaybackInput(copy, blocks(copy, maximum), true, false);
        }
        byte[] repaired = withCorrectedCrc(file);
        return new PlaybackInput(repaired == null ? file : repaired, count, false, repaired != null);
    }

                                                                                   
    static PlaybackInput forMa7(byte[] file) throws IOException {
                                                                                    
        int end = exactRootPayloadEnd(file);
        if (end < 0 && file != null && file.length >= 11 && file.length <= 16*1024*1024
                && fourcc(file,0,"MMMD") && u32be(file,4)+9 == file.length
                && file[file.length-1] == 0) end=file.length-3;
        if (end < 0 && file != null && file.length >= 12 && file.length <= 16*1024*1024
                && fourcc(file,0,"MMMD") && u32be(file,4)+10 == file.length
                && file[file.length-2] == 0x1d && (file[file.length-1]&255)==0x0f) end=file.length-4;
        if (end < 0) throw new IOException("invalid MA-7 SMAF container length");
        boolean hasAtr = false;
        for (int p=8; p<end; ) {
            Chunk top=chunk(file,p,end);
            if (fourcc(file,p,"ATR\0")) hasAtr=true;
            p=top.end;
        }
        int expected=crc(file,end);
        boolean valid=(file[end]&255)==(expected>>>8)
                && (file[end+1]&255)==(expected&255);
        if (!valid && end!=file.length-2)
            throw new IOException("bad CRC with MA-7 trailing bytes");
        byte[] data;
        if (valid) {
                                                                                  
                                                                         
            data=end+2==file.length ? file : java.util.Arrays.copyOf(file,end+2);
        } else {
            data=withCorrectedCrc(file);
            if (data==null) throw new IOException("MA-7 CRC repair failed");
        }
        boolean corrected=!valid;
        if (hasAtr) {
                                                                          
                                                                            
                                                                              
                                                                         
                                                             
            try {
                PlaybackInput fixed=forPlayback(data);
                if (fixed.omittedSamples)
                    return new PlaybackInput(fixed.bytes,MAX_BLOCKS,true,corrected);
            } catch (IOException notTheProvenPattern) {
                                                                           
            }
        }
        return new PlaybackInput(data,MAX_BLOCKS,false,corrected);
    }

                                                                                                          
    static byte[] withCorrectedCrc(byte[] file) {
        final int end = exactRootPayloadEnd(file);
        if (end < 0) return null;
        final int sum = crc(file, end);
        if (hasCrc(file, sum)) return null;
        byte[] copy = file.clone();
        storeCrc(copy, sum);
        return copy;
    }

    private static int exactRootPayloadEnd(byte[] b) {
        if (b == null || b.length < 10 || b.length > 16 * 1024 * 1024 || !fourcc(b, 0, "MMMD")
                || u32be(b, 4) + 8 != b.length) return -1;
        return b.length - 2;
    }
                                                                                  
                                                                                       
    static byte[] prepareTerminalMmf(byte[] original, PlaybackInput existing) {
                                                                                
        if(existing.bytes!=original)return existing.bytes;
        byte[] compatible=neutralizeTerminalZeroGate(original);
        return compatible!=null?compatible:original;
    }

                                                                                     
                                                                                    
    static byte[] prepareTerminalMmfForMa5(byte[] original, PlaybackInput existing) {
        if (existing.omittedSamples) return existing.bytes;
        byte[] candidate = existing.bytes;
        if (candidate == original && exactRootPayloadEnd(original) < 0) {
            if (original.length < 11 || original.length > 16 * 1024 * 1024
                    || !fourcc(original, 0, "MMMD")) return existing.bytes;
            long declared = 8L + u32be(original, 4);
            if (declared < 10 || declared >= original.length) return existing.bytes;
            int extra = original.length - (int) declared;
            boolean known = extra == 1 && original[original.length - 1] == 0
                    || extra == 2 && original[original.length - 2] == 0x1d
                                  && (original[original.length - 1] & 255) == 0x0f;
            if (!known || !verifiedRootCrc(original, (int) declared - 2))
                return existing.bytes;
            candidate = java.util.Arrays.copyOf(original, (int) declared);
        }
        byte[] compatible = neutralizeTerminalZeroGate(candidate);
        return compatible != null ? compatible : existing.bytes;
    }

    private static boolean verifiedRootCrc(byte[] data, int p) {
        int wanted = crc(data, p);
        return (data[p] & 255) == (wanted >>> 8) && (data[p + 1] & 255) == (wanted & 255);
    }

                                                                        
    static byte[] prepareTerminalMmfForMa7(PlaybackInput existing) {
        byte[] compatible = neutralizeTerminalZeroGate(existing.bytes);
        return compatible != null ? compatible : existing.bytes;
    }

    static byte[] neutralizeTerminalZeroGate(byte[] b) {
        int end=exactRootPayloadEnd(b);
        if(end<0 || !hasCrc(b,crc(b,end)))return null;
        byte[] copy=null;
        try {
            for(int i=8;i<end;) {
                Chunk t=chunk(b,i,end); i=t.end;
                int a=t.start;
                if(b[t.header]!='M'||b[t.header+1]!='T'||b[t.header+2]!='R'
                        || t.end-a<6 || b[a]!=0 || b[a+1]!=0)continue;
                Chunk seq=null;
                for(int j=a+6;j<t.end;) {
                    Chunk c=chunk(b,j,t.end);j=c.end;
                    if(fourcc(b,c.header,"Mtsq")) {
                        if(seq!=null)return null;
                        seq=c;
                    } else if(!fourcc(b,c.header,"Mtsu")&&!fourcc(b,c.header,"Mtsp"))return null;
                }
                if(seq==null) continue;
                int note=terminalZeroGateOffset(b,seq);
                if(note>=0) {
                    if(copy==null)copy=b.clone();
                    copy[note]=(byte)0xff;
                }
            }
        } catch(IOException badBoundary) { return null; }
        if(copy!=null)storeCrc(copy,crc(copy,end));
        return copy;
    }

    private static int terminalZeroGateOffset(byte[] b,Chunk s) {
        int p=s.start,last=-1,events=0;
        while(p<s.end && ++events<=200000) {
            if((b[p++]&128)!=0) {
                if(p>=s.end || (b[p++]&128)!=0)return -1;
            }
            if(p+2>s.end)return -1;
            int at=p,first=b[p++]&255,second=b[p++]&255;
            if(first==0 && second==0) {
                if(p>=s.end || b[p++]!=0)return -1;
                return p==s.end?last:-1;
            }
            last=-1;
            if(first==0) {
                if((second&48)==48) {if(p>=s.end)return -1; ++p;}
            } else if(first==255) {
                if(second==240) {
                    if(p>=s.end)return -1;
                    int n=b[p++]&255;
                    if(n==0||n>s.end-p||b[p+n-1]!=(byte)0xf7)return -1;
                    p+=n;
                } else if(second!=0)return -1;
            } else if(second==0) {
                last=at;
            } else if((second&128)!=0) {
                if(p>=s.end || (b[p++]&128)!=0)return -1;
            }
        }
        return -1;
    }

    private static int[] crcTable() {
        int[] table = new int[256];
        for (int i = 0; i < table.length; i++) {
            int value = i << 8;
            for (int k = 0; k < 8; k++)
                value = ((value << 1) ^ ((value & 0x8000) != 0 ? 0x1021 : 0)) & 0xffff;
            table[i] = value;
        }
        return table;
    }

    private static int crc(byte[] b, int end) {
        int value = 0xffff;
        for (int i = 0; i < end; i++)
            value = ((value << 8) ^ CRC16[(value >>> 8) ^ (b[i] & 255)]) & 0xffff;
        return value ^ 0xffff;
    }
    private static boolean hasCrc(byte[] b, int value) {
        return (b[b.length-2] & 255) == value >>> 8 && (b[b.length-1] & 255) == (value & 255);
    }
    private static void storeCrc(byte[] b, int value) {
        b[b.length-2] = (byte)(value >>> 8); b[b.length-1] = (byte)value;
    }

                                                                                                 
    static int midiBlocks(byte[] b) throws IOException {
        return (midiMusicMs(b) + 2000 + 19) / 20;
    }

    static final class MidiInput {
        final byte[] bytes;
        final int musicMs;
        final int repairFlags;
        MidiInput(byte[] bytes, int musicMs, int repairFlags) {
            this.bytes = bytes;
            this.musicMs = musicMs;
            this.repairFlags = repairFlags;
        }
    }

    private static final byte[] EMPTY_MIDI_TEXT = {(byte)0xff, 1, 0};

    private static final class MidiEdit {
        final int header, from, to;
        final byte[] replacement;
        MidiEdit(int header, int from, int to, byte[] replacement) {
            this.header = header; this.from = from; this.to = to; this.replacement = replacement;
        }
        int delta() { return replacement.length - (to - from); }
    }

    private static final class MidiRepairs {
        boolean multitrackFormat, sawSplit;
        int notes, fixedDivision;
        int finalLengthPos=-1, finalLength;
        final java.util.ArrayList<MidiEdit> edits = new java.util.ArrayList<>();
        final java.util.ArrayList<long[]> windows = new java.util.ArrayList<>();
        void replace(int header, int from, int to, byte[] replacement) throws IOException {
            if (edits.size() >= 2048) throw new IOException("too many MIDI compatibility edits");
            edits.add(new MidiEdit(header, from, to, replacement));
        }
        void note(int header, int offset, int status) throws IOException {
            if (++notes > 256) throw new IOException("too many MIDI marker repairs");
            replace(header, offset, offset, new byte[]{(byte)status});
        }
        void window(long start, long end) {
            sawSplit = true;
            if (start < end) windows.add(new long[]{start, end});
        }
        void sortWindows() throws IOException {
            windows.sort((a,b) -> Long.compare(a[0], b[0]));
            for (int i=1;i<windows.size();i++)
                if (windows.get(i)[0] < windows.get(i-1)[1])
                    throw new IOException("overlapping MIDI SysEx sequences");
        }
        byte[] apply(byte[] input) throws IOException {
            if (!multitrackFormat && fixedDivision==0 && finalLengthPos<0 && edits.isEmpty()) return input;
            long size = input.length;
            for (MidiEdit e : edits) size += e.delta();
            if (size < 14 || size > 16 * 1024 * 1024) throw new IOException("MIDI exceeds worker input limit");
            byte[] copy = input.clone();
            if (multitrackFormat) copy[9] = 1;
            if (fixedDivision!=0) {
                copy[12]=(byte)(fixedDivision >>> 8);
                copy[13]=(byte)fixedDivision;
            }
            if (finalLengthPos>=0)
                for (int j=0;j<4;j++) copy[finalLengthPos+j]=(byte)(finalLength >>> (24-8*j));
            if (edits.isEmpty()) return copy;
            for (int i=0;i<edits.size();) {
                if (edits.get(i).header < 0) { i++; continue; }                                   
                int p = edits.get(i).header + 4;
                long length = u32be(copy, p);
                do { length += edits.get(i++).delta(); }
                while (i<edits.size() && edits.get(i).header+4==p);
                if (length < 0 || length > size) throw new IOException("invalid normalized track length");
                for (int j=0;j<4;j++) copy[p+j]=(byte)(length >>> (24-8*j));
            }
            byte[] result = new byte[(int)size];
            int from = 0, to = 0;
            for (MidiEdit e : edits) {
                int n=e.from-from;
                System.arraycopy(copy,from,result,to,n); to+=n;
                System.arraycopy(e.replacement,0,result,to,e.replacement.length); to+=e.replacement.length;
                from=e.to;
            }
            System.arraycopy(copy,from,result,to,copy.length-from);
            return result;
        }
    }

                                                                                                                
    private static final class MidiSysEx {
        final long start;
        int packets;
        final java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
        MidiSysEx(long start) { this.start=start; }
        void append(byte[] b, int at, int n, boolean last) throws IOException {
            if (++packets > 256 || n > 65536-data.size()) throw new IOException("split MIDI SysEx exceeds limit");
            for (int i=0;i<n-(last?1:0);i++)
                if ((b[at+i]&128)!=0) throw new IOException("status within split MIDI SysEx");
            data.write(b,at,n);
        }
        byte[] complete() throws IOException {
            int n=data.size();
            if (n<2) throw new IOException("empty split MIDI SysEx");
            java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream(n+4);
            out.write(0xf0);
            int shift=0;
            while ((n >>> (shift+7)) != 0) shift+=7;
            for (;shift>0;shift-=7) out.write((n>>>shift & 127)|128);
            out.write(n&127);
            data.writeTo(out);
            return out.toByteArray();
        }
    }

    private static void checkMIDIWireOrder(java.util.List<long[]> windows,long point) throws IOException {
        if (windows==null || windows.isEmpty()) return;
        int lo=0, hi=windows.size();
        while (lo<hi) {
            int m=(lo+hi)>>>1;
            if (windows.get(m)[0]<point) lo=m+1; else hi=m;
        }
        if (lo>0 && point<windows.get(lo-1)[1])
            throw new IOException("transmitted MIDI event inside split SysEx");
    }

                                                                             
                                                                              
                                                             
    static byte[] ma7MidiPlaybackBytes(byte[] input) {
        return forMa7Midi(input).bytes;
    }

    static MidiInput forMa7Midi(byte[] input) {
        byte[] repaired=ma7RepairTypeZeroHeader(ma7RepairAudioMasterTextTail(input));
        if (repaired!=input) return new MidiInput(repaired,-1,MidiRepairNotice.HEADER);
        repaired=ma7RepairFinalMidiLength(input);
        return new MidiInput(repaired,-1,repaired==input ? 0 : MidiRepairNotice.TRACK);
    }

                                                                            
                                                                                  
    private static byte[] ma7RepairFinalMidiLength(byte[] input) {
        if(input==null||input.length<26||input.length>16*1024*1024
                ||!fourcc(input,0,"MThd")||u32be(input,4)!=6)return input;
        final int format=u16Midi(input,8), tracks=u16Midi(input,10);
        if(format>1||tracks<1||tracks>64||(format==0&&tracks!=1))return input;
        int pos=14;
        for(int i=0;i<tracks;i++){
            if(pos>input.length-8||!fourcc(input,pos,"MTrk"))return input;
            long len=u32be(input,pos+4);
            final int physical=input.length-pos-8;
            if(len<=physical){pos+=8+(int)len;continue;}
            if(i!=tracks-1||physical<4||len-physical>2||(input[input.length-3]&255)!=255
                    ||input[input.length-2]!=47||input[input.length-1]!=0)return input;
            try {
                MidiRepairs proof=new MidiRepairs();
                int musicMs=midiMusicMs(input,proof,null);
                if(proof.finalLengthPos!=pos+4||proof.finalLength!=physical
                        ||proof.multitrackFormat||proof.fixedDivision!=0||proof.sawSplit
                        ||!proof.edits.isEmpty())return input;
                byte[] candidate=proof.apply(input);
                if(candidate==input||midiMusicMs(candidate)!=musicMs)return input;
                return candidate;
            } catch(IOException invalid){return input;}
        }
        return input;
    }

                                                                               
                                                                                
    private static byte[] ma7RepairAudioMasterTextTail(byte[] input) {
        if(input==null||input.length<34||input.length>16*1024*1024
                ||!fourcc(input,0,"MThd")||u16Midi(input,8)!=1||u16Midi(input,10)<2)return input;
        long header=u32be(input,4);
        if(header<6||header>input.length-16)return input;
        int track=(int)header+8;
        for(int i=0;i<u16Midi(input,10)&&track<=input.length-8;i++){
            if(!fourcc(input,track,"MTrk"))return input;
            long len=u32be(input,track+4);
            if(len>input.length-track-8)return input;
            byte[] repaired=ma7RepairAudioMasterTrack(input,track,len);
            if(repaired!=input)return repaired;
            track+=8+(int)len;
        }
        return input;
    }

    private static byte[] ma7RepairAudioMasterTrack(byte[] input,int track,long size) {
        if(size<8||size>input.length-track-8)return input;
        int end=track+8+(int)size, tail=end-8;
        if((input[tail]&255)!=0x8F||(input[tail+1]&255)!=0xFF||(input[tail+2]&255)!=0xFF
                ||(input[tail+3]&255)<0xC0||(input[tail+4]&255)>127
                ||(input[tail+5]&255)!=255||input[tail+6]!=47||input[tail+7]!=0)return input;
        int[] cursor={track+8}; boolean marked=false;
        try {
            while(cursor[0]<tail) {
                midiVlq(input,cursor,tail);
                if(cursor[0]+2>tail||(input[cursor[0]++]&255)!=255)return input;
                int kind=input[cursor[0]++]&255;
                if(!(kind>=1&&kind<=9)&&kind!=0x51&&kind!=0x58&&kind!=0x59&&kind!=0x54)return input;
                int n=midiVlq(input,cursor,tail);
                if(n>tail-cursor[0])return input;
                if(kind>=1&&kind<=9&&n<=4096) {
                    String text=new String(input,cursor[0],n,java.nio.charset.StandardCharsets.US_ASCII);
                    if(text.contains("AudioMaster Freeware"))marked=true;
                }
                cursor[0]+=n;
            }
            if(cursor[0]!=tail||!marked)return input;
            byte[] repaired=new byte[input.length-4];
            System.arraycopy(input,0,repaired,0,tail);
            System.arraycopy(input,tail+5,repaired,tail+1,input.length-tail-5);
            int length=(int)size-4;
            for(int i=0;i<4;i++)repaired[track+4+i]=(byte)(length>>>(24-8*i));
            midiMusicMs(repaired);
            return repaired;
        }catch(IOException invalid){return input;}
    }

    private static byte[] ma7RepairTypeZeroHeader(byte[] input) {
        if(input == null || input.length < 14 || !fourcc(input,0,"MThd")
                || u16Midi(input,8)!=0 || u16Midi(input,10)<2
                || u16Midi(input,10)>64 || input.length>16*1024*1024) return input;
        byte[] candidate=input.clone();
        candidate[9]=1;
        try {
            midiMusicMs(candidate);
            return candidate;
        } catch(IOException invalid) {
            return input;
        }
    }

                                                                                                 
    static MidiInput forMidi(byte[] input) throws IOException {
        MidiRepairs repairs = new MidiRepairs();
        int musicMs = midiMusicMs(input, repairs, null);
        byte[] normalized = repairs.apply(input);
        if (normalized != input) {
            if (repairs.sawSplit) repairs.sortWindows();
            if (midiMusicMs(normalized, null, repairs.windows) != musicMs)
                throw new IOException("normalized MIDI duration changed");
        }
        int flags=repairs.multitrackFormat ? MidiRepairNotice.HEADER : 0;
        if (repairs.finalLengthPos>=0) flags|=MidiRepairNotice.TRACK;
        for (MidiEdit edit:repairs.edits)
            if (edit.header>=0) { flags|=MidiRepairNotice.TRACK; break; }
        return new MidiInput(normalized, musicMs, flags);
    }

                                                                                                       
    static int midiMusicMs(byte[] b) throws IOException {
        return midiMusicMs(b, null, null);
    }

    private static int midiMusicMs(byte[] b, MidiRepairs repairs, java.util.List<long[]> windows) throws IOException {
        return midiMusicMs(b,repairs,windows,false);
    }

    static int midiMusicMsForMa7(byte[] b) throws IOException {
        return midiMusicMs(b,null,null,true);
    }

    private static int midiMusicMs(byte[] b, MidiRepairs repairs, java.util.List<long[]> windows,
                                   boolean acceptLyricContinuation) throws IOException {
        return midiMusicMs(b,repairs,windows,acceptLyricContinuation,false);
    }

                                                                      
    static int midiDisplayMs(byte[] b) throws IOException {
        return midiMusicMs(b,null,null,true,true);
    }

    private static int midiMusicMs(byte[] b, MidiRepairs repairs, java.util.List<long[]> windows,
                                   boolean acceptLyricContinuation, boolean displayOnly) throws IOException {
        return midiMusicMs(b,repairs,windows,acceptLyricContinuation,displayOnly,null);
    }

                                                                                                
    static byte[] teakLiteMidiPlaybackBytes(byte[] original) {
        try {
            DspMidiTailCheck check = new DspMidiTailCheck();
            midiMusicMs(original,null,null,false,true,check);
            return check.rewrite(original);
        } catch (IOException | RuntimeException ignored) {
            return original;
        }
    }

    private static int midiMusicMs(byte[] b, MidiRepairs repairs, java.util.List<long[]> windows,
                                   boolean acceptLyricContinuation, boolean displayOnly,
                                   DspMidiTailCheck dsp) throws IOException {
        if (b == null || b.length < 14 || b.length > 16 * 1024 * 1024 || !fourcc(b, 0, "MThd"))
            throw new IOException("invalid MIDI header");
        long header = u32be(b, 4);
        int fmt = u16Midi(b, 8), tracks = u16Midi(b, 10), division = u16Midi(b, 12);
        if (header < 6 || header > b.length - 8L || fmt > 1 || tracks < 1 || tracks > 64
                || (fmt == 0 && tracks != 1 && repairs == null) || division == 0
                || ((division & 0x8000)!=0 && repairs==null))
            throw new IOException("MIDI Yamaha: supported SMF0/1, PPQN, up to 64 tracks");
        if (dsp != null && (fmt != 1 || tracks < 2)) throw new IOException("not SMF1");
        if (repairs != null) repairs.multitrackFormat = fmt == 0 && tracks > 1;
        int fixedTempo=0;
        if ((division&0x8000)!=0) {
            int rate=-(byte)(division>>>8), ticksPerFrame=division&255;
            if (ticksPerFrame==0 || (rate!=24 && rate!=25 && rate!=29 && rate!=30))
                throw new IOException("unsupported SMPTE time division");
                                                                                           
            fixedTempo=rate==29 ? 1001000 : 1000000;
            division=(rate==29 ? 30 : rate)*ticksPerFrame;
            repairs.fixedDivision=division;
        }
        java.util.ArrayList<long[]> tempo = new java.util.ArrayList<long[]>();
        if (fixedTempo!=0) tempo.add(new long[]{0,fixedTempo});
        int pos = 8 + (int) header;
        long last = 0;
        long firstStart = Long.MAX_VALUE;
        long otherTrackEnd = 0;
        boolean conductorOnly = true, foundSoundingNote = false;
        int events = 0;
        int foundTracks = 0;
        java.util.ArrayList<int[]> parsedTracks = repairs==null ? null : new java.util.ArrayList<>();
        while (pos < b.length) {
            if (b.length - pos < 8) {
                if (repairs != null && foundTracks == tracks && midiEotPadding(b,pos,b.length,true)) {
                    repairs.replace(-1,pos,b.length,EMPTY_BYTES);
                    break;
                }
                throw new IOException("MIDI: incomplete chunk header");
            }
            int trackHeader = pos;
            boolean isTrack = fourcc(b, pos, "MTrk");
            long len = u32be(b, pos + 4);
            pos += 8;
            boolean correctFinalLength=false;
            if (len > b.length - pos) {
                if (repairs != null && foundTracks == tracks && !isTrack &&
                        (midiEotPadding(b,trackHeader,b.length,true) || midiDownloadFooter(b,trackHeader)
                                || isCopiedMidiFooter(b,trackHeader,parsedTracks))) {
                    repairs.replace(-1,trackHeader,b.length,EMPTY_BYTES);
                    break;
                }
                if (repairs==null || !isTrack || foundTracks!=tracks-1 || b.length-pos<4
                        || len-(b.length-pos)>65536L || (b[b.length-3]&255)!=255
                        || b[b.length-2]!=47 || b[b.length-1]!=0)
                    throw new IOException("MIDI: truncated chunk");
                len=b.length-pos;
                correctFinalLength=true;
            }
            int end = pos + (int) len;
                                                                 
            if (!isTrack) {
                if(dsp!=null)throw new IOException("nonstandard SMF chunk");
                pos = end; continue;
            }
            if (++foundTracks > tracks) throw new IOException("MIDI: extra MTrk");
            if (dsp!=null) dsp.startTrack(foundTracks,trackHeader,end);
            if (fixedTempo!=0 && foundTracks==1)
                repairs.replace(trackHeader,pos,pos,new byte[]{0,(byte)255,81,3,
                        (byte)(fixedTempo>>>16),(byte)(fixedTempo>>>8),(byte)fixedTempo});
            int[] cursor = {pos}; long tick = 0; int running = 0; int markerNote = 0, lyricNote = 0; boolean eot = false;
            MidiSysEx split=null;
            while (cursor[0] < end && !eot) {
                if (++events > 1000000) throw new IOException("MIDI event limit exceeded");
                int deltaAt=cursor[0];
                long priorTick=tick;
                tick += midiVlq(b, cursor, end);
                if (cursor[0] >= end) throw new IOException("missing MIDI event");
                int statusAt=cursor[0];
                                                                                           
                long wirePoint=64L*tick+foundTracks-1;
                int st = b[cursor[0]] & 255;
                int preceding = running;
                int resumeNote = markerNote != 0 ? markerNote : lyricNote;
                int priorLyricNote = lyricNote;
                markerNote = lyricNote = 0;
                if (st >= 128) {
                    cursor[0]++;
                    running = st < 240 ? st : 0;
                } else {
                    st = running;
                    if (st == 0 && (repairs != null || acceptLyricContinuation)
                            && MidiLyricCompatibility.canResume(b, cursor[0], end, resumeNote)) {
                        if(repairs!=null) repairs.note(trackHeader, cursor[0], resumeNote);
                        st = running = resumeNote;
                    }
                    if (st == 0) throw new IOException("invalid MIDI running status");
                }
                if (st >= 128 && st < 240) {
                    if (split!=null) throw new IOException("transmitted MIDI event inside split SysEx");
                    checkMIDIWireOrder(windows,wirePoint);
                    int n = (st & 240) == 192 || (st & 240) == 208 ? 1 : 2;
                    if (cursor[0] > end - n) throw new IOException("truncated MIDI event");
                    if (displayOnly) {
                        if (foundTracks==1) conductorOnly=false;
                        int mode=st & 240;
                        if (mode==144 && b[cursor[0]+1]!=0) foundSoundingNote=true;
                    }
                    if (dsp!=null) dsp.channel(foundTracks,tick,st,b[cursor[0]]&127,n==2?b[cursor[0]+1]&127:0);
                    for (int k = 0; k < n; k++) if ((b[cursor[0]++] & 128) != 0) throw new IOException("invalid MIDI data byte");
                } else if (st == 255) {
                    if (cursor[0] >= end) throw new IOException("truncated MIDI meta event");
                    int kind = b[cursor[0]++] & 255;
                    int n = midiVlq(b, cursor, end);
                    if (n > end - cursor[0]) throw new IOException("truncated MIDI meta payload");
                    if (dsp!=null) dsp.meta(foundTracks,tick,priorTick,deltaAt,kind,n);
                                                                                                     
                                                                                          
                    if (kind == 6 && n > 0 && ((preceding & 240) == 128 || (preceding & 240) == 144))
                        markerNote = preceding;
                    if (kind == 1 && repairs != null && split == null)
                        markerNote = MidiLyricCompatibility.afterLegacyText(preceding,b,cursor[0],cursor[0]+n);
                    if (kind == 5 && (repairs != null || acceptLyricContinuation) && split == null)
                        lyricNote = MidiLyricCompatibility.afterLyric(preceding, priorLyricNote, n);
                    if (kind == 81) {
                        if (n != 3) throw new IOException("invalid MIDI tempo");
                        int v = ((b[cursor[0]] & 255) << 16) | ((b[cursor[0]+1] & 255) << 8) | (b[cursor[0]+2] & 255);
                        if (v == 0) throw new IOException("zero MIDI tempo");
                        if (fixedTempo==0) tempo.add(new long[]{tick,v});
                        else repairs.replace(trackHeader,statusAt,cursor[0]+n,EMPTY_MIDI_TEXT);
                    } else if (kind == 7 && n == 5 &&
                            b[cursor[0]] == 'S' && b[cursor[0]+1] == 'T' &&
                            b[cursor[0]+2] == 'A' && b[cursor[0]+3] == 'R' &&
                            b[cursor[0]+4] == 'T') {
                        firstStart = Math.min(firstStart, tick);
                    } else if (kind == 47) {
                        if (n != 0) throw new IOException("invalid MIDI end of track");
                        eot = true;
                    }
                    cursor[0] += n;
                } else if (st == 240 || st == 247) {
                    if (dsp!=null) throw new IOException("unverified SysEx in DSP tail candidate");
                    if (displayOnly && foundTracks==1) conductorOnly=false;
                    int n = midiVlq(b, cursor, end);
                    if (n > end - cursor[0]) throw new IOException("truncated MIDI SysEx");
                    int at = cursor[0];
                    boolean terminal=n>0 && (b[at+n-1]&255)==247;
                    if (split!=null || (repairs!=null && st==240 && !terminal)) {
                        if (split==null) split=new MidiSysEx(wirePoint);
                        else if (st!=247) throw new IOException("new F0 inside split MIDI SysEx");
                        split.append(b,at,n,terminal);
                        if (terminal) {
                            repairs.replace(trackHeader,statusAt,at+n,split.complete());
                            repairs.window(split.start,wirePoint);
                            split=null;
                        } else {
                                                                                   
                            repairs.replace(trackHeader,statusAt,at+n,EMPTY_MIDI_TEXT);
                        }
                    } else {
                        checkMIDIWireOrder(windows,wirePoint);
                        int lead = n >= 2 && (b[at] & 255) == 240 ? 1 : 0;
                        if (n <= lead + 1 || !terminal || (st == 247 && lead == 0))
                            throw new IOException("incomplete or fragmented MIDI SysEx");
                        for (int k = lead; k + 1 < n; k++)
                            if ((b[at+k] & 128) != 0) throw new IOException("status within MIDI SysEx");
                    }
                    cursor[0] += n;
                } else throw new IOException("unsupported MIDI system event");
            }
            if (split!=null) throw new IOException("unterminated split MIDI SysEx");
            if (!eot) throw new IOException("missing MIDI end of track");
                                                                                
                                                                                   
            if (correctFinalLength) {
                if (cursor[0]!=end) throw new IOException("MIDI: ambiguous final track length");
                repairs.finalLengthPos=trackHeader+4;
                repairs.finalLength=(int)len;
            }
            if (cursor[0] != end) {
                if (repairs == null || !midiEotPadding(b,cursor[0],end,false))
                    throw new IOException("MIDI: bytes after End-of-Track");
                repairs.replace(trackHeader,cursor[0],end,EMPTY_BYTES);
            }
            if (parsedTracks!=null) parsedTracks.add(new int[]{pos,cursor[0]});
            if (dsp!=null) dsp.endTrack(foundTracks,tick);
            last = Math.max(last,tick);
            if (foundTracks>1) otherTrackEnd=Math.max(otherTrackEnd,tick);
            pos = end;
        }
        if (foundTracks != tracks) throw new IOException("missing MTrk");
                                                                                               
        if (displayOnly && fmt==1 && conductorOnly && foundSoundingNote &&
                otherTrackEnd>0 && (firstStart==Long.MAX_VALUE || firstStart<otherTrackEnd)) {
            last=otherTrackEnd;
            final long displayEnd=last;
            for (int i=tempo.size()-1;i>=0;i--)
                if (tempo.get(i)[0]>displayEnd) tempo.remove(i);
        }
        java.util.Collections.sort(tempo, new java.util.Comparator<long[]>() {
            @Override public int compare(long[] a,long[] c) { return Long.compare(a[0],c[0]); }
        });
        long tick = 0, currentTempo = 500000, units = 0;
        long cueUnits = -1;
        long limit = 1798000000L * division;
        tempo.add(new long[]{last,0});
        for (long[] e : tempo) {
            long dt = e[0] - tick;
            if (dt < 0 || dt > (limit - units) / currentTempo) throw new IOException("MIDI Yamaha duration exceeds 30 minutes");
            if (dsp!=null && dsp.lastWire>=tick && dsp.lastWire<=e[0] && dsp.lastWireUsUnits<0)
                dsp.lastWireUsUnits=units+(dsp.lastWire-tick)*currentTempo;
            if (cueUnits < 0 && firstStart >= tick && firstStart <= e[0])
                cueUnits = units + (firstStart - tick) * currentTempo;
            units += dt * currentTempo; tick = e[0]; currentTempo = e[1];
        }
        if(dsp!=null) dsp.validateTime(last,units,division);
        if (cueUnits >= 0) units -= cueUnits;
        return (int)((units + division*1000L - 1) / (division*1000L));
    }

    private static final byte[] EMPTY_BYTES = new byte[0];

                                                                                                    
    private static boolean midiEotPadding(byte[] b, int p, int end, boolean outer) {
        if (end-p > 8192) return false;
                                                                       
                                                                        
                                                                            
        boolean copiedEnd=false;
        if(outer && end-p<=64)for(int i=p;i+2<end;i++)
            if((b[i]&255)==255 && b[i+1]==47 && b[i+2]==0){copiedEnd=true;break;}
        while (p<end) {
            int v=b[p]&255;
            if (v==0 || v==26 || (outer && (v==10 || v==13))) { p++; continue; }
            if (v==255 && end-p>=3 && b[p+1]==47 && b[p+2]==0) { p+=3; continue; }
            if(copiedEnd && v==47 && end-p>=2 && b[p+1]==0){p+=2;continue;}
                                                                                        
            if (outer && end-p==2 && (v==47 && b[p+1]==0 || v==255 && b[p+1]==47))
                return true;
            return false;
        }
        return true;
    }

                                                                                         
    private static boolean midiDownloadFooter(byte[] b,int p) {
        if (b.length-p > 1024) return false;
        for (int i=p;i<b.length;i++) {
            int v=b[i]&255;
            if (v!=9 && v!=10 && v!=13 && (v<32 || v>126)) return false;
        }
        while (p<b.length && (b[p]==32 || b[p]==9 || b[p]==10 || b[p]==13)) p++;
        return midiAsciiAt(b,p,"<script language") || midiAsciiAt(b,p,"<font face=");
    }

                                                                                       
    private static boolean isCopiedMidiFooter(byte[] b,int at,java.util.List<int[]> parsedTracks) {
        int n=b.length-at;
        if (n<12 || n>8192) return false;
        for (int p=at;p<=b.length-4;p++)
            if (fourcc(b,p,"MThd") || fourcc(b,p,"MTrk")) return false;
                                                                                
        int[] prefix=new int[n];
        for (int x=1,j=0;x<n;x++) {
            while (j>0 && b[at+x]!=b[at+j]) j=prefix[j-1];
            if (b[at+x]==b[at+j]) j++;
            prefix[x]=j;
        }
        for (int[] track:parsedTracks) {
            for (int x=track[0],j=0;x<track[1];x++) {
                while (j>0 && b[x]!=b[at+j]) j=prefix[j-1];
                if (b[x]==b[at+j]) j++;
                if (j==n) return true;
            }
        }
        return false;
    }

    private static boolean midiAsciiAt(byte[] b,int p,String token) {
        if (b.length-p < token.length()) return false;
        for (int i=0;i<token.length();i++) {
            int v=b[p+i]&255;
            if (v>='A' && v<='Z') v+='a'-'A';
            if (v!=token.charAt(i)) return false;
        }
        return true;
    }

    private static int u16Midi(byte[] b,int p) { return ((b[p] & 255) << 8) | (b[p+1] & 255); }
    private static int midiVlq(byte[] b,int[] p,int end) throws IOException {
        int v = 0;
        for (int i = 0; i < 4; i++) {
            if (p[0] >= end) throw new IOException("truncated MIDI VLQ");
            int a = b[p[0]++] & 255; v = (v << 7) | (a & 127);
            if ((a & 128) == 0) return v;
        }
        throw new IOException("invalid MIDI VLQ");
    }

    private static long parseTrack(byte[] b, Chunk track) throws IOException {
        if (track.size < 6) throw new IOException("short SMAF track header");
        int fmt = b[track.start] & 255;
        int seqType = b[track.start + 1] & 255;
        boolean audio = isTrack(b, track.header, "ATR");
        int timebase = b[track.start + (audio ? 4 : 2)] & 255;
        int childPos = track.start + (isTrack(b, track.header, "MTR") ? (fmt == 0 ? 6 : 20) : 6);
        if (childPos > track.end) throw new IOException("short channel status area");
        long tbMs = timebaseMs(timebase);
        long trackMs = 0;
        boolean hasSequence = false;
        long audioDataBytes = 0;
        int sampleRate = 0;
        int frameBits = 0;
        long sequenceMs = 0;
        while (childPos < track.end) {
            Chunk child = chunk(b, childPos, track.end);
            if (fourcc(b, child.header, "Mtsq")) {
                if (!isTrack(b, track.header, "MTR"))
                    throw new IOException("Mtsq is not inside a score track");
                if (seqType != 0) throw new IOException("sub-sequence timing is not verified");
                if (fmt == 2) trackMs = parseMobileSequence(b, child, tbMs);
                else if (fmt == 1) {
                    byte[] seq = SmafHuffman.decode(b, child.start, child.end);
                    trackMs = parseMobileSequence(seq, new Chunk(0,0,seq.length,seq.length), tbMs);
                }
                else if (fmt == 0) trackMs = parseHandySequence(b, child, tbMs);
                else throw new IOException("unsupported score Format Type " + fmt);
                hasSequence = true;
            } else if (fourcc(b, child.header, "Atsq")) {
                if (fmt != 0 || !isTrack(b, track.header, "ATR") || seqType != 0)
                    throw new IOException("unsupported audio sequence timing");
                sequenceMs = parseAudioSequence(b, child, tbMs, timebaseMs(b[track.start + 5] & 255));
                hasSequence = true;
            } else if (isWaveChunk(b, child.header, "Awa")) {
                if (fmt != 0 || !isTrack(b, track.header, "ATR"))
                    throw new IOException("unsupported embedded ATR wave layout");
                int waveType = ((b[track.start + 2] & 255) << 8) | (b[track.start + 3] & 255);
                                                                                 
                int codec = (waveType >>> 12) & 7;
                int rateCode = (waveType >>> 8) & 15;
                int baseBits = (waveType >>> 4) & 15;
                int[] rates = {4000, 8000, 11000, 22050, 44100};
                if (rateCode >= rates.length || (waveType & 15) != 0
                        || !((codec == 1 && baseBits == 0) || (codec == 0 && baseBits <= 3)))
                    throw new IOException(String.format(java.util.Locale.US,
                            "ATR wave type 0x%04X not supported by duration estimator", waveType));
                sampleRate = rates[rateCode];
                frameBits = (baseBits + 1) * 4 * (((waveType & 0x8000) != 0) ? 2 : 1);
                audioDataBytes = Math.addExact(audioDataBytes, child.size);
            }
            childPos = child.end;
        }
        if (childPos != track.end) throw new IOException("invalid SMAF track subchunks");
        if (isTrack(b, track.header, "ATR")) {
            if (!hasSequence || audioDataBytes == 0 || sampleRate == 0) throw new IOException("incomplete ATR track");
                                                                                            
            long denominator = (long) sampleRate * frameBits;
            long sampleMs = (audioDataBytes * 8000L + denominator - 1) / denominator;
            trackMs = Math.max(sampleMs, sequenceMs) + AUDIO_TAIL_MS;
        }
        return trackMs;
    }

    private static Var readHandyTime(byte[] b, int p, int end) throws IOException {
        if (p >= end) throw new IOException("truncated ATR timing value");
        int first = b[p++] & 255;
        if (first < 128) return new Var(first, p);
        if (p >= end || (b[p] & 128) != 0) throw new IOException("invalid ATR timing value");
        return new Var(((long) ((first & 127) + 1) << 7) | (b[p++] & 127), p);
    }

                                                                                      
    private static long parseAudioSequence(byte[] b, Chunk sq, long durationBase, long gateBase) throws IOException {
        return parseAudioSequence(b, sq, durationBase, gateBase, null);
    }

    private static long parseAudioSequence(byte[] b, Chunk sq, long durationBase, long gateBase, int[] waves) throws IOException {
        int p = sq.start;
        long timeline = 0, end = 0;
        while (p < sq.end) {
            if (p + 4 <= sq.end && b[p] == 0 && b[p+1] == 0 && b[p+2] == 0 && b[p+3] == 0) break;
            Var delta = readHandyTime(b, p, sq.end); p = delta.next;
            timeline = checkedAdd(timeline, delta.value * durationBase);
            end = Math.max(end, timeline);
            if (p >= sq.end) throw new IOException("truncated ATR event");
            int event = b[p++] & 255;
            if (event == 0) {
                if (p >= sq.end) throw new IOException("truncated ATR control");
                int control = b[p++] & 255;
                if ((control & 0x30) == 0x30) p = skip(b, p, 1, sq.end);
            } else if (event == 0xff) {
                if (p >= sq.end) throw new IOException("truncated ATR system event");
                int status = b[p++] & 255;
                if (status == 0xf0) {
                    if (p >= sq.end) throw new IOException("truncated ATR SysEx length");
                    int length = b[p++] & 255;
                    p = skip(b, p, length, sq.end);
                } else if (status != 0) throw new IOException("unverified ATR system event " + status);
            } else {
                int wave = event & 63;
                if (wave == 0 || wave == 63) throw new IOException("reserved ATR wave event " + event);
                Var gate = readHandyTime(b, p, sq.end); p = gate.next;
                if (waves != null) waves[0]++;
                end = Math.max(end, checkedAdd(timeline, gate.value * gateBase));
            }
        }
        return end;
    }

    private static long parseMobileSequence(byte[] b, Chunk sq, long timebaseMs) throws IOException {
        int p = sq.start;
        long tick = 0;
        long endTick = 0;
        boolean eos = false;
        while (p < sq.end) {
            if (p + 4 <= sq.end && b[p] == 0 && b[p + 1] == 0 && b[p + 2] == 0 && b[p + 3] == 0) {
                p += 4;
                eos = true;
                break;
            }
            long delta;
            Var vlq = readVlq(b, p, sq.end);
            delta = vlq.value;
            p = vlq.next;
            tick = checkedAdd(tick, delta);
            endTick = Math.max(endTick, tick);
            if (p >= sq.end) throw new IOException("truncated Mtsq event");
            int status = b[p++] & 255;
            if ((status & 0x80) == 0) throw new IOException("invalid Mtsq status byte");
            int kind = status & 0xf0;
            if (kind == 0x80 || kind == 0x90) {
                p = skip(b, p, 1, sq.end);
                if (kind == 0x90) p = skip(b, p, 1, sq.end);
                Var gate = readVlq(b, p, sq.end); p = gate.next;
                endTick = Math.max(endTick, checkedAdd(tick, gate.value));
            } else if (kind == 0xa0 || kind == 0xb0 || kind == 0xe0) {
                p = skip(b, p, 2, sq.end);
            } else if (kind == 0xc0 || kind == 0xd0) {
                p = skip(b, p, 1, sq.end);
            } else if (status == 0xf0) {
                Var length = readVlq(b, p, sq.end); p = length.next;
                if (length.value > Integer.MAX_VALUE) throw new IOException("oversized SysEx in Mtsq");
                p = skip(b, p, (int) length.value, sq.end);
            } else if (status == 0xff) {
                if (p >= sq.end) throw new IOException("truncated Mtsq meta event");
                int meta = b[p++] & 255;
                if (meta == 0x00) {             }
                else if (meta == 0x2f) { eos = true; break; }
                else {
                    Var length = readVlq(b, p, sq.end); p = length.next;
                    if (length.value > Integer.MAX_VALUE) throw new IOException("oversized Mtsq meta event");
                    p = skip(b, p, (int) length.value, sq.end);
                }
            } else {
                throw new IOException("unverified Mtsq event status " + status);
            }
        }
        if (p > sq.end || (!eos && p != sq.end) || sq.start==sq.end) throw new IOException("Mtsq has no complete sequence");
        long ms;
        try { ms = Math.multiplyExact(endTick, timebaseMs); }
        catch (ArithmeticException e) { throw new IOException("Mtsq duration overflow", e); }
        return ms;
    }

                                                                                         
    private static long parseHandySequence(byte[] b, Chunk sq, long timebaseMs) throws IOException {
        int p = sq.start;
        long ticks = 0;
        while (p < sq.end) {
            int durationByte = b[p++] & 255;
            long duration = durationByte;
            if ((durationByte & 0x80) != 0) {
                if (p >= sq.end) throw new IOException("truncated Handy Phone duration");
                duration = (((long) (durationByte & 0x7f) + 1) << 7) | (b[p++] & 255);
            }
            if (p + 2 > sq.end) throw new IOException("truncated Handy Phone event");
            int first = b[p] & 255, second = b[p + 1] & 255, third = p+2<sq.end? b[p+2]&255:-1;
            int eventBytes;
            boolean eos = false;
            if (first == 0) {
                if(second==0 && third<0) throw new IOException("truncated Handy Phone end marker");
                if ((second & 0x30) == 0x30) eventBytes = 3;
                else if (second == 0 && third == 0) { eventBytes = 3; eos = true; }
                else eventBytes = 2;
            } else if (first == 0xff) {
                if (second == 0xf0) { if(third<0) throw new IOException("truncated Handy Phone SysEx"); eventBytes = third + 3; }
                else if (second != 0 && (second & 0xf0) == 0x10) eventBytes = 2;
                else if (second != 0) eventBytes = 3;
                else eventBytes = 2;
            } else if ((second & 0x80) == 0) eventBytes = 2;
            else eventBytes = 3;
            if (eventBytes > sq.end - p) throw new IOException("Handy Phone event exceeds Mtsq boundary");
            p += eventBytes;
            ticks = checkedAdd(ticks, duration);
            if (eos) break;
        }
        try { return Math.multiplyExact(ticks, timebaseMs); }
        catch (ArithmeticException e) { throw new IOException("Handy Phone duration overflow", e); }
    }

    private static long timebaseMs(int value) throws IOException {
        switch (value) {
            case 0x00: return 1;
            case 0x01: return 2;
            case 0x02: return 4;
            case 0x03: return 5;
            case 0x10: return 10;
            case 0x11: return 20;
            case 0x12: return 40;
            case 0x13: return 50;
            default: throw new IOException("reserved SMAF timebase " + value);
        }
    }

    private static Var readVlq(byte[] b, int p, int end) throws IOException {
        long value = 0;
        for (int i = 0; i < 5; i++) {
            if (p >= end) throw new IOException("truncated SMAF variable-length value");
            int x = b[p++] & 255;
            if (value > (Long.MAX_VALUE >>> 7)) throw new IOException("SMAF variable-length overflow");
            value = (value << 7) | (x & 0x7f);
            if ((x & 0x80) == 0) return new Var(value, p);
        }
        throw new IOException("overlong SMAF variable-length value");
    }

    private static long checkedAdd(long a, long b) throws IOException {
        try { return Math.addExact(a, b); }
        catch (ArithmeticException e) { throw new IOException("SMAF timeline overflow", e); }
    }

    private static int skip(byte[] b, int p, int n, int end) throws IOException {
        if (n < 0 || p < 0 || (long) p + n > end) throw new IOException("truncated SMAF event data");
        return p + n;
    }

    private static Chunk chunk(byte[] b, int p, int parentEnd) throws IOException {
        if (p < 0 || (long) p + 8 > parentEnd) throw new IOException("truncated SMAF chunk header");
        long n = u32be(b, p + 4);
        long start = (long) p + 8;
        long end = start + n;
        if (end > parentEnd || end > Integer.MAX_VALUE) throw new IOException("SMAF chunk exceeds parent");
        return new Chunk(p, (int) start, (int) end, (int) n);
    }

    private static long u32be(byte[] b, int p) {
        return ((b[p] & 255L) << 24) | ((b[p + 1] & 255L) << 16) | ((b[p + 2] & 255L) << 8) | (b[p + 3] & 255L);
    }

    private static boolean fourcc(byte[] b, int p, String id) {
        if (p < 0 || p + 4 > b.length || id.length() != 4) return false;
        for (int i = 0; i < 4; i++) if ((byte) id.charAt(i) != b[p + i]) return false;
        return true;
    }

    private static boolean isTrack(byte[] b, int p, String id) {
        return id != null && id.length() == 3 && p >= 0 && p + 4 <= b.length
                && b[p] == id.charAt(0) && b[p + 1] == id.charAt(1) && b[p + 2] == id.charAt(2);
    }
    private static boolean isWaveChunk(byte[] b, int p, String id) {
        return p >= 0 && p + 3 <= b.length && b[p] == id.charAt(0) && b[p + 1] == id.charAt(1)
                && b[p + 2] == id.charAt(2);
    }

    private static final class Chunk {
        final int header, start, end, size;
        Chunk(int header, int start, int end, int size) { this.header = header; this.start = start; this.end = end; this.size = size; }
    }

    private static final class Var {
        final long value; final int next;
        Var(long value, int next) { this.value = value; this.next = next; }
    }
}
