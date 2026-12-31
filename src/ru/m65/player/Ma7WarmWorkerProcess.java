package ru.m65.player.r53beta;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

                                                                                
                                                                                    
final class Ma7WarmWorkerProcess implements Closeable {
    private static final long INITIAL_MS=45000, OPEN_MS=45000, TRACK_CLOSE_MS=16000;
    private final Process child;
    private final InputStream input;
    private final OutputStream output;
    private final ByteArrayOutputStream diagnostic=new ByteArrayOutputStream();
    private final Thread stderrReader;
    private volatile boolean closed, busy;
    private volatile IOException feedFailure;
    private volatile boolean stopSent;
    private volatile Session active;
    private volatile FutureTask<?> openingTask;
    private volatile boolean cancelTrackOpening;

                                                                                           
    boolean cancelBeforeTrackReady() {
        if(active!=null)return false;
        cancelTrackOpening=true;
        FutureTask<?> task=openingTask;
        if(task!=null)task.cancel(false);
        return true;
    }

    static Ma7WarmWorkerProcess start(List<String> command,Map<String,String> environment,
                                     String cwd) throws IOException {
        Ma7WarmWorkerProcess worker=new Ma7WarmWorkerProcess(YamahaRuntimeCommand.start(command,environment,cwd,false),null);
        try {
            worker.awaitMarker("RDY7",INITIAL_MS);
            return worker;
        } catch(IOException e) {
            worker.close();
            throw new IOException("MA-7 prewarm failed: "+worker.diagnosticText(),e);
        }
    }

    private Ma7WarmWorkerProcess(Process process,String tracePath) {
        WineFileTrace.markProcessStart(tracePath, "MA7-warm");
        child=process;input=child.getInputStream();output=child.getOutputStream();
        stderrReader=new Thread(()->{
            byte[] buf=new byte[2048];
            try(InputStream stderr=child.getErrorStream()) {
                int n;
                while((n=stderr.read(buf))>=0) {
                    WineFileTrace.append(tracePath,buf,n);
                    synchronized(diagnostic) {
                        if(diagnostic.size()>=65536)diagnostic.reset();
                        diagnostic.write(buf,0,n);
                    }
                }
            }catch(IOException ignored) { }
        },"ma7-warm-stderr");
        stderrReader.setDaemon(true);stderrReader.start();
    }
    boolean alive() { if(closed)return false; try{child.exitValue();return false;}
        catch(IllegalThreadStateException stillRunning){return true;} }
    private static int u32(byte[] b,int at) { return (b[at]&255) | ((b[at+1]&255)<<8)
            | ((b[at+2]&255)<<16) | ((b[at+3]&255)<<24); }
    private static void writeLe32(OutputStream o,int v)throws IOException{
        o.write(v);o.write(v>>>8);o.write(v>>>16);o.write(v>>>24);
    }
    private static byte[] readFully(InputStream in,int length)throws IOException{
        byte[] bytes=new byte[length];int offset=0;
        while(offset<length){int n=in.read(bytes,offset,length-offset);
            if(n<0)throw new IOException("MA-7 closed its stream early");
            offset+=n;
        }
        return bytes;
    }
    private <T> T timed(long millis,java.util.concurrent.Callable<T> operation,String stage)throws IOException {
        FutureTask<T> task=new FutureTask<T>(operation);
        boolean opening="track-start".equals(stage);
        if(opening) {
            openingTask=task;
            if(cancelTrackOpening)task.cancel(false);
        }
        Thread reader=new Thread(task,"ma7-warm-"+stage);reader.setDaemon(true);reader.start();
        try{return task.get(millis,TimeUnit.MILLISECONDS);}
        catch(java.util.concurrent.CancellationException e){close();throw new IOException("MA-7 track start cancelled",e);}
        catch(TimeoutException e){close();throw withDiagnostics("MA-7 timeout at "+stage,e);}
        catch(InterruptedException e){Thread.currentThread().interrupt();close();throw withDiagnostics("MA-7 interrupted at "+stage,e);}
        catch(ExecutionException e){
                                                                                    
                                                                              
                                                                          
            if("track-start".equals(stage)) {
                try { stderrReader.join(600); }
                catch(InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            IOException failure=withDiagnostics("MA-7 failed at "+stage,e.getCause());
            close();
            throw failure;
        } finally {
            if(opening)openingTask=null;
        }
    }
    private void awaitMarker(String expected,long timeout)throws IOException {
        byte[] bytes=timed(timeout,()->readFully(input,4),"ready");
        if(!Arrays.equals(bytes,expected.getBytes("US-ASCII"))) {
            close();throw withDiagnostics("invalid MA-7 ready marker",null);
        }
    }
    Session begin(byte[] mmfd)throws IOException { return begin(mmfd,false); }
    synchronized Session begin(byte[] mmfd,boolean midi)throws IOException {
        if(cancelTrackOpening)throw new IOException("MA-7 track start cancelled");
        if(!alive() || busy)throw new IOException("MA-7 warm guest not idle");
        if(mmfd==null || mmfd.length<(midi?14:10) || mmfd.length>YamahaWorkerProcess.MAX_MMFD_BYTES)
            throw new IOException("invalid MA-7 input size");
        if(midi ? (mmfd[0]!='M'||mmfd[1]!='T'||mmfd[2]!='h'||mmfd[3]!='d')
                : (mmfd[0]!='M'||mmfd[1]!='M'||mmfd[2]!='M'||mmfd[3]!='D'))
            throw new IOException("invalid MA-7 input signature");
        busy=true;feedFailure=null;stopSent=false;
        byte[] inputData=mmfd.clone();
        Thread feeder=new Thread(()->{
            try { synchronized(output) {
                output.write(midi?new byte[]{'M','I','D','7'}:new byte[]{'O','P','E','N'});
                writeLe32(output,inputData.length);output.write(inputData);output.flush();
            }}catch(IOException e){feedFailure=e;}
        },"ma7-warm-input");feeder.setDaemon(true);feeder.start();
        try {
            Session session=timed(OPEN_MS,()->{
                byte[] h=readFully(input,8);
                if(h[0]!='D'||h[1]!='U'||h[2]!='R'||h[3]!='7')
                    throw new IOException("missing MA-7 Yamaha duration report");
                int ms=u32(h,4);
                YamahaPcmStream pcm=YamahaPcmStream.open(input,48000);
                return new Session(pcm,ms);
            },"track-start");
            active=session;
            if(cancelTrackOpening){close();throw new IOException("MA-7 track start cancelled");}
            return session;
        }catch(IOException e){busy=false;throw e;}
    }
    final class Session {
        final YamahaPcmStream pcm;
        final int durationMs;
        private boolean done;
        private Session(YamahaPcmStream pcm,int durationMs){this.pcm=pcm;this.durationMs=durationMs;}
                                                                 
        void drainAfterGapStop()throws IOException {
            timed(1500,()->{
                while(pcm.readBlock()!=null) {                              }
                return null;
            },"gap-stop-drain");
        }
        void finish()throws IOException { finishWithTimeout(TRACK_CLOSE_MS); }
                                                                                 
                                                                               
        void finishAfterManualStop()throws IOException { finishWithTimeout(900); }
        private void finishWithTimeout(long timeoutMs)throws IOException {
            if(done)return;
            if(!pcm.ended())throw new IOException("MA-7 PCM end marker not consumed");
            awaitMarker("RDY7",timeoutMs);
            if(feedFailure!=null)throw withDiagnostics("MA-7 input transfer failed",feedFailure);
            done=true;
            busy=false;active=null;
        }
        boolean ended(){return done;}
    }
    void requestStop(){
        if(!alive() || !busy || stopSent)return;
        synchronized(output) {
            if(stopSent || !busy || !alive())return;
            stopSent=true;                                                         
            try{output.write(new byte[]{'S','T','O','P'});output.flush();}
            catch(IOException ignored) { }
        }
    }
    String diagnosticText(){synchronized(diagnostic){return diagnostic.toString();}}
    private IOException withDiagnostics(String msg,Throwable e){
        String diag=diagnosticText();return new IOException(diag.isEmpty()?msg:msg+": "+diag,e);
    }
    boolean closeIdle(){
        if(busy){close();return false;}
        if(closed)return false;
        closed=true;
        try{output.close();if(child.waitFor(1500,TimeUnit.MILLISECONDS))return child.exitValue()==0;}
        catch(Exception ignored) { }
        child.destroyForcibly();return false;
    }
    @Override public void close(){
        if(closed)return;
        closed=true;
        child.destroyForcibly();
    }
}
