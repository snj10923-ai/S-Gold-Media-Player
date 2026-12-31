package ru.m65.player.r53beta;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.util.*;
import java.util.concurrent.Semaphore;

public final class WineWorkerService extends Service {
    private static final Semaphore SLOTS=new Semaphore(8);
    private void requireClient(){
        int uid=Binder.getCallingUid();
                                                                            
                                                                             
        if(uid!=getApplicationInfo().uid || uid==android.os.Process.myUid())
            throw new SecurityException("Untrusted Wine client");
    }
    @Override public IBinder onBind(Intent intent){return api;}
    private final Binder api=new Binder(){
        @Override protected boolean onTransact(int code,Parcel d,Parcel r,int f) throws android.os.RemoteException{
            if(code==WineRemoteClient.CHECK){
                d.enforceInterface(WineRemoteClient.TOKEN);
                requireClient();
                String id=d.readString();
                if(d.dataAvail()!=0 || id==null || !id.matches("[0-9a-f]{32}"))
                    throw new SecurityException("Invalid isolation test request");
                int caller=Binder.getCallingUid();
                long identity=Binder.clearCallingIdentity();
                String result;
                try{result=WineIsolationCheck.runLocal(id,caller);}
                finally{Binder.restoreCallingIdentity(identity);}
                r.writeNoException();r.writeString(result);
                return true;
            }
            if(code!=WineRemoteClient.RUN)return super.onTransact(code,d,r,f);
            d.enforceInterface(WineRemoteClient.TOKEN);
            requireClient();
            IBinder owner=d.readStrongBinder();
            int mode=d.readInt(), blocks=d.readInt(),flags=d.readInt(),kind=d.readInt();
            boolean tuned=d.readInt()!=0, interp=d.readInt()!=0, merge=d.readInt()!=0;
            if(d.dataAvail()!=0 || owner==null || mode<1 || mode>6 || (mode==1 && (blocks<1||blocks>YamahaPlaybackDuration.MA5_PLAYBACK_MAX_BLOCKS||flags!=0||kind!=1)))
                throw new SecurityException("Invalid Wine request");
            if(!SLOTS.tryAcquire()){
                r.writeNoException();r.writeString("Wine Helper busy");return true;
            }
            Process p=null;
            ParcelFileDescriptor[] input=null,output=null,errors=null;
            boolean transferred=false;
            try{
                long orig=Binder.clearCallingIdentity();
                try{p=launch(mode,blocks,flags,kind,tuned,interp,merge);}finally{Binder.restoreCallingIdentity(orig);}
                input=ParcelFileDescriptor.createPipe();output=ParcelFileDescriptor.createPipe();errors=ParcelFileDescriptor.createPipe();
                Process running=p;
                IBinder.DeathRecipient died=()->kill(running,true);
                owner.linkToDeath(died,0);
                Thread watcher=new Thread(()->{
                    try{running.waitFor();}catch(InterruptedException e){Thread.currentThread().interrupt();kill(running,true);}
                    finally{owner.unlinkToDeath(died,0);SLOTS.release();}
                },"wine-worker-life");
                watcher.setDaemon(true);watcher.start();transferred=true;
                pump(new ParcelFileDescriptor.AutoCloseInputStream(input[0]),p.getOutputStream(),"input",true);
                pump(p.getInputStream(),new ParcelFileDescriptor.AutoCloseOutputStream(output[1]),"pcm",true);
                pump(p.getErrorStream(),new ParcelFileDescriptor.AutoCloseOutputStream(errors[1]),"stderr",true);
                r.writeNoException();r.writeString(null);r.writeStrongBinder(new WorkerControl(running,Binder.getCallingUid()));
                input[1].writeToParcel(r,0);output[0].writeToParcel(r,0);errors[0].writeToParcel(r,0);
            }catch(Exception e){
                if(p!=null)kill(p,true);
                r.setDataPosition(0);r.setDataSize(0);
                r.writeNoException();r.writeString("Wine Helper: "+e.getClass().getSimpleName()+": "+e.getMessage());
            }finally{
                if(!transferred){SLOTS.release();close(input,0);close(output,1);close(errors,1);}
                close(input,1);close(output,0);close(errors,0);
            }
            return true;
        }
    };
    private Process launch(int mode,int blocks,int flags,int kind,boolean tuned,boolean interp,boolean merge)throws IOException{
        if(mode<1||mode>6) throw new IOException("Unknown Wine worker");
        if(merge && mode!=6) throw new IOException("Нельзя смешивать PCM и журнал Wine");
        File exe=new File(getApplicationInfo().nativeLibraryDir,"libsgmp_player_bridge.so");
        if(!exe.isFile() || !exe.canExecute()) throw new IOException("Отсутствует Wine launcher");
        return new ProcessBuilder(exe.getAbsolutePath(),"--sgmp-player",Integer.toString(mode),
                                  interp?"interp":"default",Integer.toString(blocks))
                   .redirectErrorStream(merge).start();
    }
    private static void pump(InputStream in,OutputStream out,String name,boolean flush){
        Thread t=new Thread(()->{
            try(InputStream source=in;OutputStream sink=out){
                byte[] b=new byte[32768];
                for(int n;(n=source.read(b))!=-1;){sink.write(b,0,n);if(flush)sink.flush();}
            }catch(IOException ignored){}
        },"wine-pipe-"+name);t.setDaemon(true);t.start();
    }
    private static void close(ParcelFileDescriptor[] a,int i){if(a!=null)WineRemoteClient.close(a[i]);}
    private static void kill(Process p,boolean force){
        p.destroy();
        if(force)try{p.destroyForcibly();}catch(UnsupportedOperationException ignored){}
    }
    private final class WorkerControl extends Binder{
        private final Process p;private final int uid;
        WorkerControl(Process p,int uid){this.p=p;this.uid=uid;}
        @Override protected boolean onTransact(int c,Parcel data,Parcel reply,int f) throws android.os.RemoteException{
            if(c!=WineRemoteClient.STATUS && c!=WineRemoteClient.STOP)return super.onTransact(c,data,reply,f);
            data.enforceInterface(WineRemoteClient.CONTROL);requireClient();
            if(Binder.getCallingUid()!=uid)throw new SecurityException("Wrong process owner");
            int arg=data.readInt();if(data.dataAvail()!=0)throw new SecurityException("Invalid process request");
            if(c==WineRemoteClient.STOP)kill(p,arg!=0);
            int exit;try{exit=p.exitValue();}catch(IllegalThreadStateException running){exit=Integer.MIN_VALUE;}
            reply.writeNoException();reply.writeInt(exit);return true;
        }
    }
}
