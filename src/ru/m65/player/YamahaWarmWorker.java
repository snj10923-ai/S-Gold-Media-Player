package ru.m65.player.r53beta;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

                                                                        
                                                                                            
final class YamahaWarmWorker implements Closeable {
    private static final int BATCH = 8;
    private static final ScheduledThreadPoolExecutor TIMER = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r,"yamaha-warm-watchdog"); t.setDaemon(true); return t;
    });
    static { TIMER.setRemoveOnCancelPolicy(true); }
    private final Process child;
    private final InputStream in;
    private final OutputStream out;
    private volatile boolean closed;
    private volatile Consumer<String> listener;
    private volatile boolean busy;
    private volatile boolean initialized;
    private final StringBuilder diagnostics = new StringBuilder();
    private YamahaWarmWorker(Process child, Consumer<String> listener, String tracePath) {
        WineFileTrace.markProcessStart(tracePath, "MA5-warm");
        this.child=child; this.listener=listener; in=new BufferedInputStream(child.getInputStream(),32768); out=child.getOutputStream();
        Thread stderr=new Thread(() -> {
            try (InputStream err=child.getErrorStream()) {
                StringBuilder line=new StringBuilder(); int c;
                byte[] buf=new byte[4096]; int n;
                while ((n=err.read(buf))!=-1) { WineFileTrace.append(tracePath, buf, n); for(int i=0;i<n;i++) {
                    c=buf[i]&255;
                    if(c==10) {
                        String s=line.toString().trim(); line.setLength(0);
                        synchronized(diagnostics) {
                            diagnostics.append(s).append('\n');
                            if(diagnostics.length()>16384) diagnostics.delete(0,diagnostics.length()-16384);
                        }
                        Consumer<String> l=this.listener;
                        if(l!=null && (s.startsWith("YAMAHA_STAGE=") || s.startsWith("EmuInitialize"))) l.accept(s);
                    } else if(line.length()<512) line.append((char)c);
                }}
            } catch(IOException ignored) { }
        },"yamaha-warm-stderr"); stderr.setDaemon(true); stderr.start();
    }
    static YamahaWarmWorker start(YamahaRuntimeCommand c, Consumer<String> listener) throws IOException {
        return start(c.argv,c.environment,c.workingDirectory,listener,null);
    }
    static YamahaWarmWorker start(YamahaRuntimeCommand c, Consumer<String> listener, Consumer<YamahaWarmWorker> opened) throws IOException {
        return start(c.argv,c.environment,c.workingDirectory,listener,opened);
    }
    static YamahaWarmWorker start(YamahaRuntimeCommand c, Consumer<String> listener, Consumer<YamahaWarmWorker> opened, long timeoutMs) throws IOException {
        return start(c.argv,c.environment,c.workingDirectory,listener,opened,timeoutMs);
    }
    static YamahaWarmWorker start(List<String> argv, Map<String,String> env, String cwd, Consumer<String> listener) throws IOException {
        return start(argv,env,cwd,listener,null);
    }
    static YamahaWarmWorker start(List<String> argv, Map<String,String> env, String cwd, Consumer<String> listener, Consumer<YamahaWarmWorker> opened) throws IOException {
        return start(argv,env,cwd,listener,opened,30000);
    }
    private static YamahaWarmWorker start(List<String> argv, Map<String,String> env, String cwd, Consumer<String> listener, Consumer<YamahaWarmWorker> opened, long timeoutMs) throws IOException {
        YamahaWarmWorker w=new YamahaWarmWorker(YamahaRuntimeCommand.start(argv,env,cwd,false),listener,null);
        try { if(opened!=null)opened.accept(w); w.timed(timeoutMs,()->{w.ready();return null;}); w.initialized=true; return w; }
        catch(IOException e){w.close();throw new IOException("warm startup failed: "+e+"\n"+w.diagnosticText(),e);}
    }
    boolean alive(){if(closed)return false;try{child.exitValue();return false;}catch(IllegalThreadStateException e){return true;}}
    String diagnosticText(){synchronized(diagnostics){return diagnostics.toString();}}
    private interface IO<T>{T run()throws IOException;}
    private <T> T timed(long ms,IO<T> io)throws IOException {
        if(!alive())throw new IOException("warm worker closed");
        ScheduledFuture<?> timeout=TIMER.schedule(this::close,ms,TimeUnit.MILLISECONDS);
        try { T value=io.run(); if(closed)throw new IOException("warm worker timeout or stopped"); return value; }
        catch(IOException e){close();throw e;}
        finally {timeout.cancel(false);}
    }
    private void ready()throws IOException {
        byte[] sig=new byte[4]; new DataInputStream(in).readFully(sig);
        if(!Arrays.equals(sig,new byte[]{'R','D','Y','1'}))throw new IOException("bad warm-ready marker");
    }
    private static void le32(OutputStream o,int v)throws IOException{for(int i=0;i<4;i++)o.write(v>>>(i*8));}
    Session begin(byte[] mmf,int blocks,Consumer<String> l)throws IOException {return begin(mmf,blocks,false,l);}
    Session begin(byte[] mmf,int blocks,boolean midi,Consumer<String> l)throws IOException {
        return begin(mmf,blocks,midi,false,l);
    }
    Session beginAdaptiveMmf(byte[] mmf,int blocks,Consumer<String> l)throws IOException {
        return begin(mmf,blocks,false,true,l);
    }
    private Session begin(byte[] mmf,int blocks,boolean midi,boolean adaptive,Consumer<String> l)throws IOException {
        if(mmf==null||mmf.length<(midi?14:10)||mmf.length>YamahaWorkerProcess.MAX_MMFD_BYTES||mmf[0]!='M'||(midi?(mmf[1]!='T'||mmf[2]!='h'||mmf[3]!='d'):(mmf[1]!='M'||mmf[2]!='M'||mmf[3]!='D'||blocks<1||blocks>YamahaPlaybackDuration.MA5_PLAYBACK_MAX_BLOCKS)))throw new IOException("invalid Yamaha request");
        synchronized(this) {
            if(closed || busy || !initialized)throw new IOException("warm worker unavailable or busy");
            busy=true;listener=l;
        }
        try {
            return timed(30000,()->{
                out.write(midi?new byte[]{'S','M','F','1'}:new byte[]{'M','M','F',adaptive?(byte)'2':(byte)'1'});
                le32(out,midi?0:blocks);le32(out,mmf.length);out.write(mmf);out.flush();
                int resolved=blocks;
                if(adaptive){
                    byte[] h=new byte[8];new DataInputStream(in).readFully(h);
                    if(h[0]!='D'||h[1]!='U'||h[2]!='R'||h[3]!='1')throw new IOException("missing MMF duration header");
                    resolved=(h[4]&255)|((h[5]&255)<<8)|((h[6]&255)<<16)|((h[7]&255)<<24);
                    if(resolved<1||resolved>blocks)throw new IOException("bad MMF duration block count");
                }
                return new Session(YamahaPcmStream.open(in),resolved,midi);
            });
        } catch(IOException e){close();throw new IOException("warm track startup failed: "+e+"\n"+diagnosticText(),e);}
    }
                                                                                         
    void cancelStartup(){close();}
    final class Session implements Closeable {
        private final YamahaPcmStream pcm;
        private int remaining, granted;
        final int plannedBlocks;
        private final boolean midi;
        private boolean done;
        Session(YamahaPcmStream pcm,int blocks,boolean midi){this.pcm=pcm;remaining=blocks;plannedBlocks=blocks;this.midi=midi;}
        byte[] readBlock()throws IOException {
            if(done)return null;
            return timed(5000,()->{
                if(midi){out.write(1);out.flush();byte[] b=pcm.readBlock();if(b==null)complete();return b;}
                if(remaining>0&&granted==0){granted=Math.min(BATCH,remaining);out.write(granted);out.flush();}
                byte[] block=pcm.readBlock();
                if(block==null){if(remaining!=0)throw new IOException("early warm EOS");complete();return null;}
                if(block.length!=YamahaPcmStream.MAX_BLOCK_FRAMES*4||remaining<=0||granted<=0)throw new IOException("unexpected warm PCM block");
                --remaining;--granted;return block;
            });
        }
        private void complete()throws IOException{ready();done=true;busy=false;listener=null;}
        boolean ended(){return done;}
                                                                                         
        @Override public void close(){
            if(done)return;
            try {timed(3000,()->{
                if(midi){out.write(0);out.flush();if(pcm.readBlock()!=null)throw new IOException("missing MIDI cancellation EOS");complete();return null;}
                while(granted>0){byte[] b=pcm.readBlock();if(b==null||b.length!=YamahaPcmStream.MAX_BLOCK_FRAMES*4)throw new IOException("bad cancelled PCM");--granted;--remaining;}
                if(remaining>0){out.write(0);out.flush();}
                if(pcm.readBlock()!=null)throw new IOException("missing warm cancellation EOS");
                complete();return null;
            });}catch(IOException ignored){YamahaWarmWorker.this.close();}
        }
    }
                                                                                        
                                                                                                      
    boolean closeIdle() {
        synchronized(this) {
            if (closed) return false;
            if (!initialized || busy) { close(); return false; }
            closed=true;listener=null;
        }
        try {
            out.close();
                                                                                                       
            long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(1500);
            while (System.nanoTime()<deadline) {
                try { return child.exitValue()==0; }
                catch(IllegalThreadStateException running) { Thread.sleep(25); }
            }
        } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
          catch(IOException ignored) { }
        try{child.destroyForcibly();}catch(Throwable e){child.destroy();}
        return false;
    }
    @Override public synchronized void close(){
        if(closed)return;closed=true;listener=null;
                                                                                                   
        try{child.destroyForcibly();}catch(Throwable e){child.destroy();}
    }
}
