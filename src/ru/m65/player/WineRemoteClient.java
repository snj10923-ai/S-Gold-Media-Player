package ru.m65.player.r53beta;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class WineRemoteClient implements ServiceConnection {
    static final String APP="ru.m65.player.single568";
    static final String SERVICE="ru.m65.player.r53beta.WineWorkerService";
    static final String TOKEN=APP+".worker";
    static final String CONTROL=APP+".process";
    static final int RUN=1, CHECK=2, STATUS=1, STOP=2;
    private static volatile WineRemoteClient instance;
    private final Context context;
    private final IBinder owner=new Binder();
    private IBinder remote;
    private boolean bound;
    private WineRemoteClient(Context c){context=c.getApplicationContext();}
    static synchronized void install(Context c) {
        if(instance!=null)return;
        WineRemoteClient x=new WineRemoteClient(c);
        instance=x;
        YamahaRuntimeCommand.remoteFactory=x::launch;
    }
    private synchronized IBinder connect() throws IOException {
        if(remote!=null && remote.isBinderAlive()) return remote;
        if(!bound){
            try {
                bound=context.bindService(new Intent().setComponent(new ComponentName(context.getPackageName(),SERVICE)),this,Context.BIND_AUTO_CREATE);
            } catch(RuntimeException e) {throw new IOException("Wine helper unavailable",e);}
            if(!bound) throw new IOException("Не удалось подключиться к изолированному сервису Wine");
        }
        long deadline=SystemClock.elapsedRealtime()+8000;
        while(remote==null || !remote.isBinderAlive()){
            long left=deadline-SystemClock.elapsedRealtime();
            if(left<=0)throw new IOException("Wine Helper не ответил");
            try{wait(left);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("Wine Helper interrupted",e);}
        }
        return remote;
    }
    @Override public synchronized void onServiceConnected(ComponentName n,IBinder b){remote=b;notifyAll();}
    @Override public synchronized void onServiceDisconnected(ComponentName n){remote=null;notifyAll();}
    @Override public synchronized void onBindingDied(ComponentName n){reset();}
    @Override public synchronized void onNullBinding(ComponentName n){reset();}
    private void reset(){if(bound){try{context.unbindService(this);}catch(RuntimeException ignored){} bound=false;}remote=null;notifyAll();}
    static String checkIsolation(String id)throws IOException {
        WineRemoteClient client=instance;
        if(client==null)throw new IOException("Wine Helper unavailable");
        Parcel data=Parcel.obtain(),reply=Parcel.obtain();
        try {
            data.writeInterfaceToken(TOKEN);data.writeString(id);
            if(!client.connect().transact(CHECK,data,reply,0))
                throw new IOException("Изолированный сервис не поддерживает проверку");
            reply.readException();
            String result=reply.readString();if(result==null)throw new IOException("Ответ Helper пуст");
            return result;
        }catch(android.os.RemoteException | RuntimeException e){throw new IOException("Wine Helper check failed",e);}
        finally{data.recycle();reply.recycle();}
    }
    private Process launch(List<String> args,Map<String,String> env,String dir,boolean merge)throws IOException{
        if(args==null || args.size()<6)throw new IOException("Invalid Yamaha worker request");
        String dos=args.get(5);
        int mode,blocks=1,flags=0,kind=1;
        switch(dos){
            case "C:\\atsma2\\atsma2_mmf_pcm_worker.exe":
                if(args.size()!=9)throw new IOException("Invalid MA-5 request");
                mode=1; blocks=Integer.parseInt(args.get(6));flags=Integer.parseInt(args.get(7));kind=Integer.parseInt(args.get(8));break;
            case "C:\\atsma2\\atsma2_smf_pcm_worker.exe":mode=2;break;
            case "C:\\atsma2\\atsma2_mmf_warm_worker.exe":mode=3;break;
            case "C:\\atsma7\\sgmp_ma7_selector5_worker.exe":mode=4;break;
            case "C:\\atsma7\\sgmp_ma7_warm_worker.exe":mode=5;break;
            case "C:\\atsma7\\ma7_duration_probe.exe":mode=6;break;
            default:throw new IOException("Unknown Yamaha worker");
        }
        boolean tuned=env!=null && env.containsKey("BOX64_DYNACACHE_FOLDER");
        boolean interpreter=env!=null && "0".equals(env.get("BOX64_DYNAREC"));
        Parcel data=Parcel.obtain(), reply=Parcel.obtain();
        ParcelFileDescriptor in=null,out=null,err=null;
        try{
            IBinder svc=connect();
            data.writeInterfaceToken(TOKEN);data.writeStrongBinder(owner);
            data.writeInt(mode);data.writeInt(blocks);data.writeInt(flags);data.writeInt(kind);
            data.writeInt(tuned?1:0);data.writeInt(interpreter?1:0);data.writeInt(merge?1:0);
            if(!svc.transact(RUN,data,reply,0))throw new IOException("Wine Helper protocol mismatch");
            reply.readException();
            String failure=reply.readString();if(failure!=null)throw new IOException(failure);
            IBinder control=reply.readStrongBinder();
            in=ParcelFileDescriptor.CREATOR.createFromParcel(reply);
            out=ParcelFileDescriptor.CREATOR.createFromParcel(reply);
            err=ParcelFileDescriptor.CREATOR.createFromParcel(reply);
            RemoteProcess p=new RemoteProcess(control,in,out,err);
            in=out=err=null;
            return p;
        }catch(android.os.RemoteException | RuntimeException e){throw new IOException("Wine Helper request failed",e);}
        finally{close(in);close(out);close(err);data.recycle();reply.recycle();}
    }
    static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
    private static final class RemoteProcess extends Process {
        private final IBinder control;
        private final OutputStream in;
        private final InputStream out,err;
        private volatile int exit=Integer.MIN_VALUE;
        RemoteProcess(IBinder control,ParcelFileDescriptor in,ParcelFileDescriptor out,ParcelFileDescriptor err){
            this.control=control;this.in=new ParcelFileDescriptor.AutoCloseOutputStream(in);
            this.out=new ParcelFileDescriptor.AutoCloseInputStream(out);this.err=new ParcelFileDescriptor.AutoCloseInputStream(err);
        }
        @Override public OutputStream getOutputStream(){return in;}
        @Override public InputStream getInputStream(){return out;}
        @Override public InputStream getErrorStream(){return err;}
        private int call(int command,int arg){
            Parcel d=Parcel.obtain(),r=Parcel.obtain();
            try{d.writeInterfaceToken(CONTROL);d.writeInt(arg);if(!control.transact(command,d,r,0))return 255;r.readException();return r.readInt();}
            catch(android.os.RemoteException|RuntimeException e){return 255;}
            finally{d.recycle();r.recycle();}
        }
        @Override public int exitValue(){int result=exit;if(result==Integer.MIN_VALUE)result=call(STATUS,0);
            if(result==Integer.MIN_VALUE)throw new IllegalThreadStateException("Wine still running");exit=result;return result;}
        @Override public int waitFor() throws InterruptedException{
            for(;;){try{return exitValue();}catch(IllegalThreadStateException running){Thread.sleep(20);}}
        }
        @Override public boolean waitFor(long timeout,TimeUnit u)throws InterruptedException{
            long deadline=SystemClock.elapsedRealtime()+Math.max(0,u.toMillis(timeout));
            do{try{exitValue();return true;}catch(IllegalThreadStateException running){}
              long wait=deadline-SystemClock.elapsedRealtime();if(wait<=0)return false;Thread.sleep(Math.min(20,wait));
            }while(true);
        }
        @Override public void destroy(){call(STOP,0);close(in);close(out);close(err);}
        @Override public Process destroyForcibly(){call(STOP,1);close(in);close(out);close(err);return this;}
    }
}
