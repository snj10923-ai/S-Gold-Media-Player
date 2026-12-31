package ru.m65.player.r53beta;

import java.io.*;

                                                                              
final class YamahaMp3Encoder implements Closeable {
    static { System.loadLibrary("yamaha_mp3"); }
    private long handle;
    private boolean finished;
    private static native long nOpenAtRate(int rate);
    private static native byte[] nEncode(long h, byte[] pcm);
    private static native byte[] nFlush(long h);
    private static native byte[] nTag(long h);
    private static native void nClose(long h);
    YamahaMp3Encoder() throws IOException { this(32000); }
    YamahaMp3Encoder(int rate) throws IOException {
        if(rate!=32000 && rate!=48000)throw new IOException("unsupported MP3 rate");
        handle=nOpenAtRate(rate); if(handle==0)throw new IOException("Yamaha LAME init failed");
    }
    void encode(byte[] pcm, RandomAccessFile out) throws IOException {
        if(handle==0||finished)throw new IOException("encoder closed");
        byte[] mp3=nEncode(handle,pcm); if(mp3==null)throw new IOException("Yamaha LAME encode failed");
        out.write(mp3);
    }
    void finish(RandomAccessFile out) throws IOException {
        if(handle==0||finished)throw new IOException("encoder closed");
        byte[] tail=nFlush(handle); if(tail==null)throw new IOException("Yamaha LAME flush failed");
        out.write(tail);
        byte[] tag=nTag(handle);                                              
        if(tag==null||tag.length>out.length())throw new IOException("Yamaha LAME tag failed");
        out.seek(0);out.write(tag);finished=true;
    }
    @Override public void close(){if(handle!=0){nClose(handle);handle=0;}}
}
