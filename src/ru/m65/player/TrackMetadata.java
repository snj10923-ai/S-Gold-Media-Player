package ru.m65.player.r53beta;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

                                                                                            
final class TrackMetadata {
    private static final int TEXT_BYTES = 4096, TAG_BYTES = 256 * 1024;
    private static final long FILE_LIMIT = 512L * 1024 * 1024;
    private static final String TITLE="Название", ARTIST="Исполнитель", ALBUM="Альбом",
            COMPOSER="Композитор", GENRE="Жанр", DATE="Дата", COPYRIGHT="Авторские права",
            COMMENT="Комментарий", TRACK="Дорожка";
    private TrackMetadata() {}

    static final class Details {
        final Map<String,String> tags;
        final String embeddedText;
        Details(Map<String,String> tags, String embeddedText) {
            this.tags=tags; this.embeddedText=embeddedText;
        }
    }

    static Map<String,String> read(InputStream source) throws IOException {
        return readDetails(source).tags;
    }

    static Details readDetails(InputStream source) throws IOException {
        if (source == null) throw new IOException("No input");
        BufferedInputStream in = new BufferedInputStream(source);
        Map<String,String> out = new LinkedHashMap<>();
        MidiText lyrics = new MidiText();
        in.mark(12);
        byte[] head = bytes(in, 8);
        in.reset();
        String root = id(head, 0, 4);
        if ("MMMD".equals(root)) smaf(in, out);
        else if ("MThd".equals(root)) midi(in, out, lyrics);
        else if ("RIFF".equals(root)) wave(in, out);
        else if ("ID3".equals(id(head,0,3))) {
            byte[] hdr = bytes(in,10);
            int size = synchsafe(hdr,6);
            if (size >= 0 && size <= TAG_BYTES) id3(hdr,bytes(in,size),out);
        } else if ("#!AMR".equals(id(head,0,5))) amrTail(in, out);
        return new Details(out,lyrics.value());
    }

    private static void smaf(InputStream in, Map<String,String> out) throws IOException {
        long left = u32(bytes(in,8),4,false)-2;
        if (left < 0 || left > 16L * 1024 * 1024) return;
        for (int i=0;i<256 && left>=8;i++) {
            byte[] h=bytes(in,8); long n=u32(h,4,false);
            if (n>left-8) return;
            String k=id(h,0,4);
            if ("CNTI".equals(k) && n>=5 && n<=TAG_BYTES) {
                byte[] b=bytes(in,(int)n);
                String cs=smafCharset(b[2]&255);
                if (cs!=null) smafList(b,5,cs,out);
            } else if ("OPDA".equals(k) && n<=TAG_BYTES) {
                byte[] b=bytes(in,(int)n);
                for (int p=0;p+8<=b.length;) {
                    long count=u32(b,p+4,false);
                    if (count>b.length-p-8) break;
                    int stop=p+8+(int)count;
                    if ("Dch".equals(id(b,p,3))) {
                        String cs=smafCharset(b[p+3]&255);
                        if (cs!=null) for (int q=p+8;q+4<=stop;) {
                            int len=u16(b,q+2);
                            if (len>stop-q-4) break;
                            put(out,smafLabel(id(b,q,2)),decode(b,q+4,len,cs));
                            q+=4+len;
                        }
                    }
                    p=stop;
                }
            } else if ("MTR".equals(id(h,0,3)) || "ATR".equals(id(h,0,3)) || "GTR".equals(id(h,0,3))) {
                break;                                               
            } else skip(in,n);
            left-=n+8;
        }
    }

    private static String smafLabel(String key) {
        switch(key) {
            case "ST": return TITLE; case "AN": return ARTIST; case "SW": return COMPOSER;
            case "CR": return COPYRIGHT; case "GR": return "Managed By"; default: return null;
        }
    }
    private static String smafCharset(int type) {
        switch(type) {
            case 0: return "Shift_JIS"; case 1: case 255: return "ISO-8859-1";
            case 3: return "GB2312"; case 4: return "Big5"; case 5: return "KOI8-R";
            case 0x20: case 0x24: return "UTF-16BE"; case 0x23: return "UTF-8"; default: return null;
        }
    }
    private static void smafList(byte[] b,int at,String cs,Map<String,String> out) {
        String s=decode(b,at,b.length-at,cs);
        for (int p=0;p+3<=s.length() && s.charAt(p+2)==':';) {
            String key=s.substring(p,p+2); p+=3;
            StringBuilder v=new StringBuilder();
            while (p<s.length()) {
                char c=s.charAt(p++);
                if (c==',') break;
                if (c=='\\' && p<s.length()) {
                    char next=s.charAt(p);
                    if (next==','||next=='\\') {c=next;p++;}
                }
                if (v.length()<TEXT_BYTES) v.append(c);
            }
            put(out,smafLabel(key),v.toString());
        }
    }

                                                                                             
    private static final class MidiText {
        static final int LIMIT=16384, LINE_LIMIT=512;
        final StringBuilder text=new StringBuilder();
        int lines;
        boolean cr, truncated;
        void append(String fragment) {
            for (int i=0;i<fragment.length() && !truncated;) {
                int cp=fragment.codePointAt(i);
                i+=Character.charCount(cp);
                if (cp=='\n' && cr) { cr=false; continue; }
                cr=cp=='\r';
                if (cr) cp='\n';
                else if (cp=='\t') cp=' ';
                if (cp!='\n' && (Character.isISOControl(cp) || Character.getType(cp)==Character.FORMAT
                        || cp>=0xd800 && cp<=0xdfff)) continue;
                if (text.length()+Character.charCount(cp)>LIMIT || cp=='\n' && lines>=LINE_LIMIT) {
                    truncated=true; break;
                }
                if (cp=='\n') lines++;
                text.appendCodePoint(cp);
            }
        }
        void appendTrack(MidiText track) {
            String content=track.text.toString().trim();
            if (content.isEmpty()) return;
            if (text.length()>0) append("\n\n");
            append(content);
            truncated |= track.truncated;
        }
        String value() {
            String result=text.toString().trim();
            return !result.isEmpty() && truncated ? result+"\n…" : result;
        }
    }

    private static void midi(InputStream in, Map<String,String> out, MidiText lyrics) throws IOException {
        long hs=u32(bytes(in,8),4,false);
        if (hs<6||hs>4096) return;
        byte[] h=bytes(in,(int)hs);
        int fmt=u16(h,0), tracks=u16(h,2);
        if (fmt>2||tracks<1||tracks>256) return;
        long budget=16L*1024*1024;
        for (int i=0, found=0;i<512 && found<tracks && budget>=8;i++) {
            byte[] th=bytes(in,8); long n=u32(th,4,false);
            if (n>budget-8) return;
            if ("MTrk".equals(id(th,0,4))) {
                if (n<=2L*1024*1024) midiTrack(bytes(in,(int)n),fmt,tracks,found,out,lyrics);
                else skip(in,n);
                found++;
            } else skip(in,n);
            budget-=n+8;
        }
    }
    private static void midiTrack(byte[] b,int fmt,int tracks,int track,Map<String,String> out,MidiText lyrics) {
        int[] p={0};
        int running=0, lyricNote=0;
                                                                                       
        boolean sequence=track==0 && ((fmt==0 && tracks==1) || fmt==1);
        boolean partTrack=false;
        MidiText trackLyrics=new MidiText();
        String title=null, comment=null;
        while (p[0]<b.length) {
            if (vlq(b,p)<0 || p[0]>=b.length) return;
            int s=b[p[0]]&255, preceding=running, priorLyricNote=lyricNote;
            lyricNote=0;
            if (s>=128) p[0]++;
            else if (running!=0) s=running;
            else if (MidiLyricCompatibility.canResume(b,p[0],b.length,priorLyricNote)) s=priorLyricNote;
            else return;
            if (s==0xff || s==0xf0 || s==0xf7) {
                running=0;
                int type=-1;
                if (s==0xff) { if (p[0]>=b.length) return; type=b[p[0]++]&255; }
                int len=vlq(b,p);
                if (len<0 || len>b.length-p[0]) return;
                if (type==0x2f) {
                    if (len==0 && p[0]==b.length) {
                        if (sequence && (fmt==0 || !partTrack)) {
                            if (title!=null) put(out,TITLE,title);
                            if (comment!=null) put(out,COMMENT,comment);
                        }
                        lyrics.appendTrack(trackLyrics);
                    }
                    return;
                }
                if (type==5) {
                    lyricNote=MidiLyricCompatibility.afterLyric(preceding,priorLyricNote,len);
                    if (len>0 && !trackLyrics.truncated) {
                        trackLyrics.append(text(b,p[0],len));
                        if (len>TEXT_BYTES) trackLyrics.truncated=true;
                    }
                }
                if (type==2) put(out,COPYRIGHT,text(b,p[0],len));
                else if (sequence && type==3 && title==null) title=text(b,p[0],len);
                else if (sequence && type==1 && comment==null) comment=text(b,p[0],len);
                if (type==4 || type==0x20 || type==0x21) partTrack=true;
                p[0]+=len;
            } else if (s>=0x80 && s<=0xef) {
                partTrack=true;
                running=s;
                int count=((s&0xe0)==0xc0)?1:2;
                if (count>b.length-p[0]) return;
                for(int i=0;i<count;i++) if ((b[p[0]++]&255)>=128) return;
            } else return;
        }
    }
    private static int vlq(byte[] b,int[] p) {
        int value=0;
        for (int n=0;n<4 && p[0]<b.length;n++) {
            int v=b[p[0]++]&255; value=(value<<7)|(v&127);
            if(v<128) return value;
        }
        return -1;
    }

    private static void wave(InputStream in,Map<String,String> out) throws IOException {
        byte[] h=bytes(in,12); long left=u32(h,4,true)-4;
        if (!"WAVE".equals(id(h,8,4)) || left<0 || left>FILE_LIMIT) return;
        for (int i=0;i<1024 && left>=8;i++) {
            h=bytes(in,8); long n=u32(h,4,true), padded=n+(n&1);
            if (padded>left-8) return;
            String k=id(h,0,4);
            if ("LIST".equals(k) && n>=4 && n<=TAG_BYTES) {
                byte[] b=bytes(in,(int)n);
                if ("INFO".equals(id(b,0,4))) for(int p=4;p+8<=b.length;) {
                    long len=u32(b,p+4,true);
                    if (len+(len&1)>b.length-p-8) break;
                    put(out,riffLabel(id(b,p,4)),text(b,p+8,(int)len));
                    p+=8+(int)(len+(len&1));
                }
            } else if (("id3 ".equals(k)||"ID3 ".equals(k)) && n>=10 && n<=TAG_BYTES) {
                byte[] b=bytes(in,(int)n);
                int len=synchsafe(b,6);
                if (len>=0 && len<=b.length-10) id3(Arrays.copyOf(b,10),Arrays.copyOfRange(b,10,10+len),out);
            } else skip(in,n);
            skip(in,n&1);left-=8+padded;
        }
    }
    private static String riffLabel(String key) {
        switch(key) {
            case "INAM": return TITLE; case "IART": return ARTIST; case "IPRD": return ALBUM;
            case "IGNR": return GENRE; case "ICRD": return DATE; case "ICOP": return COPYRIGHT;
            case "ICMT": return COMMENT; case "ITRK": return TRACK; case "ISFT": return "Программа";
            default: return null;
        }
    }
    private static void id3(byte[] h,byte[] b,Map<String,String> out) {
        if (!"ID3".equals(id(h,0,3))) return;
        int v=h[3]&255, flags=h[5]&255;
        if (v<2||v>4||(flags&0x80)!=0 || (v==2&&(flags&0x40)!=0)) return;
        int p=0, hdr=v==2?6:10;
        if ((flags&0x40)!=0) {
            if (b.length<4) return;
            long ext=v==4?synchsafe(b,0):u32(b,0,false)+4;
            if (ext<4||ext>b.length) return;
            p=(int)ext;
        }
        while(p+hdr<=b.length && b[p]!=0) {
            String key=id(b,p,v==2?3:4);
            long n=v==2?(u32(b,p+2,false)&0xffffff):v==4?synchsafe(b,p+4):u32(b,p+4,false);
            boolean unsupported=v==3&&(b[p+9]&0xe0)!=0 || v==4&&(b[p+9]&0x4f)!=0;
            p+=hdr;
            if(n<0||n>b.length-p) return;
            String label=id3Label(key);
            if (!unsupported && n>1 && label!=null) {
                int enc=b[p]&255;
                String cs=enc==0?"ISO-8859-1":enc==1?"UTF-16":enc==2?"UTF-16BE":enc==3?"UTF-8":null;
                if(cs!=null) put(out,label,decode(b,p+1,(int)n-1,cs));
            }
            p+=(int)n;
        }
    }
    private static String id3Label(String k) {
        switch(k) {
            case "TIT2": case "TT2": return TITLE; case "TPE1": case "TP1": return ARTIST;
            case "TALB": case "TAL": return ALBUM; case "TCOM": case "TCM": return COMPOSER;
            case "TCON": case "TCO": return GENRE; case "TYER": case "TYE": case "TDRC": return DATE;
            case "TRCK": case "TRK": return TRACK; case "TCOP": case "TCR": return COPYRIGHT;
            default: return null;
        }
    }
    private static void amrTail(InputStream in,Map<String,String> out) throws IOException {
                                                                                     
        byte[] b=new byte[8192],tail=new byte[128];
        long read=0; int kept=0;
        for(int n;(n=in.read(b))!=-1;) {
            read+=n;if(read>16L*1024*1024) return;
            if(n>=128) {System.arraycopy(b,n-128,tail,0,128);kept=128;}
            else if(n>0) {
                int prefix=Math.min(kept,128-n);
                System.arraycopy(tail,kept-prefix,tail,0,prefix);
                System.arraycopy(b,0,tail,prefix,n);kept=prefix+n;
            }
        }
        if(kept==128 && "TAG".equals(id(tail,0,3))) {
            put(out,TITLE,text(tail,3,30));put(out,ARTIST,text(tail,33,30));put(out,ALBUM,text(tail,63,30));
            put(out,DATE,text(tail,93,4));put(out,COMMENT,text(tail,97,tail[125]==0?28:30));
            if(tail[125]==0 && tail[126]!=0) put(out,TRACK,Integer.toString(tail[126]&255));
        }
    }

    private static String text(byte[] b,int off,int n) {
        n=Math.min(n,TEXT_BYTES);
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b,off,n)).toString();
        } catch (CharacterCodingException e) {return decode(b,off,n,"ISO-8859-1");}
    }
    private static String decode(byte[] b,int off,int n,String charset) {
        return new String(b,off,Math.min(n,TEXT_BYTES),Charset.forName(charset));
    }
    private static void put(Map<String,String> out,String label,String value) {
        if(label==null||out.size()>=24||out.containsKey(label)) return;
        StringBuilder s=new StringBuilder();
        for (int i=0;i<value.length()&&s.length()<512;i++) {
            char c=value.charAt(i);
            if(c==0) break;
            if(Character.isWhitespace(c)) s.append(' ');
            else if(!Character.isISOControl(c)&&Character.getType(c)!=Character.FORMAT)s.append(c);
        }
        String v=s.toString().trim();if(!v.isEmpty())out.put(label,v);
    }
    private static int synchsafe(byte[] b,int p) {
        int value=0;
        for(int i=0;i<4;i++){int x=b[p+i]&255;if(x>=128)return -1;value=(value<<7)|x;}
        return value;
    }
    private static int u16(byte[] b,int p){return (b[p]&255)<<8|(b[p+1]&255);}
    private static long u32(byte[] b,int p,boolean le) {
        long n=0;for(int i=0;i<4;i++) n=(n<<8)|(b[p+(le?3-i:i)]&255);return n;
    }
    private static String id(byte[] b,int p,int n){return new String(b,p,n,StandardCharsets.ISO_8859_1);}
    private static byte[] bytes(InputStream in,int n) throws IOException {
        byte[] b=new byte[n];for(int p=0;p<n;){
            int r=in.read(b,p,n-p);if(r<0)throw new EOFException("Truncated metadata container");
            if(r==0){int x=in.read();if(x<0)throw new EOFException();b[p++]=(byte)x;}else p+=r;
        }return b;
    }
    private static void skip(InputStream in,long n) throws IOException {
        while(n>0){long r=in.skip(n);if(r>0)n-=r;else if(in.read()<0)throw new EOFException();else n--;}
    }
}
