package ru.m65.player.r53beta;
import java.io.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
                                                                                                                  
final class YamahaMidiPcmSpool implements AutoCloseable {
    private static final long LIMIT = 64L*1024*1024;
    private static final int FRAME_BYTES=4;
    final int rate;
    private final RandomAccessFile io;
    private long frames;
    private boolean ended, closed;
    private IOException error;
    YamahaMidiPcmSpool(File dir,int rate)throws IOException{
        if(rate!=32000&&rate!=48000)throw new IOException("unexpected Yamaha PCM rate");
        this.rate=rate;
        File path=File.createTempFile("sgmp-midi-seek-", ".pcm",dir);
        RandomAccessFile opened;
        try { opened=new RandomAccessFile(path,"rw"); }
        catch(IOException e){path.delete();throw e;}
                                                                       
                                                                     
        if(!path.delete()) {
            try { opened.close(); } finally { path.delete(); }
            throw new IOException("Cannot unlink temporary Yamaha PCM");
        }
        io=opened;
    }
    long frameAt(long ms){return Math.max(0,Math.min(ms,86400000L))*rate/1000L;}
    synchronized void append(byte[] pcm)throws IOException {
        if(closed||ended||error!=null)throw new IOException("Yamaha PCM capture is not active");
        if(pcm==null||pcm.length==0||(pcm.length%FRAME_BYTES)!=0||pcm.length>2560)
            throw new IOException("invalid Yamaha PCM capture block");
        if(frames+pcm.length/FRAME_BYTES>LIMIT/FRAME_BYTES)throw new IOException("Yamaha PCM capture limit");
        io.seek(frames*FRAME_BYTES); io.write(pcm);
        frames+=pcm.length/FRAME_BYTES;
        notifyAll();
    }
    synchronized void finish(){ended=true;notifyAll();}
    synchronized void fail(IOException issue){error=issue;notifyAll();}
    synchronized boolean await(long frame,long lookahead,long timeoutMs,BooleanSupplier cancelled)throws IOException{
        if(frame<0||frame>LIMIT/FRAME_BYTES||lookahead<1||lookahead>rate)throw new IOException("invalid Yamaha PCM position");
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while(true){
            if(closed||cancelled.getAsBoolean())return false;
            if(error!=null)throw error;
            if(frames>=frame+lookahead||(ended&&frames>frame))return true;
            if(ended)return false;
            long left=deadline-System.nanoTime();
            if(left<=0)return false;
            try{wait(Math.max(1,Math.min(50,TimeUnit.NANOSECONDS.toMillis(left))));}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException("Yamaha PCM wait interrupted");}
        }
    }
                                                                                  
    synchronized boolean awaitComplete(long frame,long timeoutMs,BooleanSupplier cancelled)throws IOException{
        if(frame<0||frame>LIMIT/FRAME_BYTES)throw new IOException("invalid Yamaha PCM position");
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while(true){
            if(closed||cancelled.getAsBoolean())return false;
            if(error!=null)throw error;
            if(ended)return frames>frame;
            long left=deadline-System.nanoTime();
            if(left<=0)return false;
            try{wait(Math.max(1,Math.min(50,TimeUnit.NANOSECONDS.toMillis(left))));}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException("Yamaha PCM wait interrupted");}
        }
    }
    synchronized byte[] read(long frame,int maxFrames)throws IOException {
        if(frame<0||maxFrames<1||maxFrames>640)throw new IOException("invalid Yamaha PCM read");
        if(closed)throw new IOException("Yamaha PCM closed");
        if(error!=null)throw error;
        if(frame>=frames)return ended?null:new byte[0];
        int n=(int)Math.min(maxFrames,frames-frame);
        byte[] pcm=new byte[n*FRAME_BYTES];
        io.seek(frame*FRAME_BYTES);io.readFully(pcm);
        return pcm;
    }
    @Override public synchronized void close()throws IOException {
        if(closed)return;
        closed=true;notifyAll();
        io.close();
    }
}
