package ru.m65.player.r53beta;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

                                                                                
                                                                               
final class Ma7ReferenceDurationWorker implements Closeable {
    static final int MAX_BYTES=16*1024*1024, MAX_MS=36000000;
    interface Launcher { Process start() throws IOException; }
    private final Launcher launcher;
    private final long coldMs,warmMs;
    private volatile boolean closed;
    private Process idle;
    Ma7ReferenceDurationWorker(Launcher launcher) { this(launcher,15000,5000); }
    Ma7ReferenceDurationWorker(Launcher launcher,long coldMs,long warmMs) {
        this.launcher=launcher;this.coldMs=coldMs;this.warmMs=warmMs;
    }
    private static boolean alive(Process p) {
        if(p==null)return false;
        try{p.exitValue();return false;}catch(IllegalThreadStateException running){return true;}
    }
    private static void kill(Process p) {
        if(p==null)return;
        try{p.destroyForcibly();}catch(RuntimeException ignored){}
        try{p.getOutputStream().close();}catch(IOException ignored){}
        try{p.getInputStream().close();}catch(IOException ignored){}
        try{p.getErrorStream().close();}catch(IOException ignored){}
    }
    private static final class Attempt {
        private Process p;
        private boolean abandoned;
        Attempt(Process p){this.p=p;}
        synchronized boolean attach(Process x){if(abandoned)return false;p=x;return true;}
        synchronized Process abandon(){abandoned=true;Process x=p;p=null;return x;}
        synchronized Process take(){Process x=p;p=null;return x;}
    }
    private static void readFully(InputStream in,byte[] b)throws IOException {
        int pos=0;while(pos<b.length){int n=in.read(b,pos,b.length-pos);if(n<0)throw new IOException("MA7 duration EOF");if(n>0)pos+=n;}
    }
    private static boolean marker(byte[] b,String s){return b[0]==s.charAt(0)&&b[1]==s.charAt(1)&&b[2]==s.charAt(2)&&b[3]==s.charAt(3);}
    private static void ready(InputStream in)throws IOException {
        byte[] b=new byte[4];readFully(in,b);if(!marker(b,"RDY7"))throw new IOException("MA7 duration missing RDY7");
    }
    private static int request(Process p,byte[] bytes,boolean midi)throws IOException {
        OutputStream out=p.getOutputStream();InputStream in=p.getInputStream();
        out.write(midi?new byte[]{'M','I','D','7'}:new byte[]{'O','P','E','N'});
        int n=bytes.length;out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);
        out.write(bytes);out.flush();
        byte[] response=new byte[8];readFully(in,response);
        if(!marker(response,"DUR7"))throw new IOException("MA7 duration missing DUR7");
        int value=(response[4]&255)|((response[5]&255)<<8)|((response[6]&255)<<16)|((response[7]&255)<<24);
        ready(in);                                               
        return value>0&&value<=MAX_MS?value:-1;
    }
    synchronized int query(byte[] bytes,boolean midi,BooleanSupplier cancelled) {
        if(closed||cancelled.getAsBoolean()||bytes==null||bytes.length<14||bytes.length>MAX_BYTES)return -1;
        Process previous=idle;idle=null;
        if(!alive(previous)){kill(previous);previous=null;}
        final Process reuse=previous;
        final Attempt attempt=new Attempt(reuse);
        FutureTask<Integer> task=new FutureTask<>(()->{
            Process p=reuse;
            if(p==null){
                p=launcher.start();
                if(!attempt.attach(p)){kill(p);throw new IOException("MA7 duration abandoned");}
                final Process guest=p;
                Thread stderr=new Thread(()->{
                    try(InputStream in=guest.getErrorStream()){byte[] b=new byte[1024];while(in.read(b)>=0){                     }}
                    catch(IOException ignored){}
                },"ma7-ref-stderr");stderr.setDaemon(true);stderr.start();
                ready(p.getInputStream());
            }
            return request(p,bytes,midi);
        });
        Thread io=new Thread(task,"ma7-ref-pipe");io.setDaemon(true);io.start();
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(reuse==null?coldMs:warmMs);
        try {
            while(!closed&&!cancelled.getAsBoolean()){
                long left=deadline-System.nanoTime();if(left<=0)break;
                try{
                    int value=task.get(Math.min(left,TimeUnit.MILLISECONDS.toNanos(100)),TimeUnit.NANOSECONDS);
                    if(!closed&&!cancelled.getAsBoolean()){
                        idle=attempt.take();return value;
                    }
                    break;
                }catch(TimeoutException retry){}
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(Exception unavailable){                                }
        finally{
                                                                                   
            Process abandoned=attempt.abandon();task.cancel(true);kill(abandoned);
        }
        return -1;
    }
    @Override public void close(){
        closed=true;
                                                                                  
        Thread cleanup=new Thread(()->{synchronized(this){kill(idle);idle=null;}},"ma7-ref-close");cleanup.setDaemon(true);cleanup.start();
    }
}
