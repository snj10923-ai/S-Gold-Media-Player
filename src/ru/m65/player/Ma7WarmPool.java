package ru.m65.player.r53beta;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

                                                                                     
final class Ma7WarmPool implements Closeable {
    interface Factory { Ma7WarmWorkerProcess create() throws IOException; }
    private final Factory factory;
    private FutureTask<Ma7WarmWorkerProcess> pending;
    private Ma7WarmWorkerProcess current;
    private boolean closed, enabled, failed;
    Ma7WarmPool(Factory factory){this.factory=factory;}
    synchronized void warm(){
        if(closed||failed)return;
        enabled=true;
        if(pending!=null||(current!=null&&current.alive()))return;
        pending=new FutureTask<Ma7WarmWorkerProcess>(()->{
            Ma7WarmWorkerProcess w=factory.create();
            synchronized(this){if(closed||failed){w.close();throw new IOException("MA-7 pool closed");}current=w;}
            return w;
        });
        Thread thread=new Thread(pending,"ma7-prewarm");thread.setDaemon(true);thread.start();
    }
    Ma7WarmWorkerProcess acquire(BooleanSupplier cancelled)throws IOException {
        FutureTask<Ma7WarmWorkerProcess> task;
        synchronized(this){
            if(closed)return null;
            if(failed)throw new IOException("MA-7 prewarm disabled after previous failure");
            if(current!=null&&current.alive()&&pending==null)return current;
            warm();task=pending;
        }
        if(task==null)return null;
        while(!cancelled.getAsBoolean()) {
            try {
                Ma7WarmWorkerProcess w=task.get(100,TimeUnit.MILLISECONDS);
                synchronized(this){if(pending==task)pending=null;if(closed)return null;}
                return w.alive()?w:null;
            } catch(TimeoutException retry) { }
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
            catch(ExecutionException e){synchronized(this){failed=true;if(pending==task)pending=null;}
                throw new IOException("MA-7 prewarm failed",e.getCause());}
        }
        return null;
    }
    synchronized void disable(){failed=true;if(current!=null){current.close();current=null;}}
    synchronized void replenish(){
        if(current!=null && !current.alive())current=null;
        if(enabled&&!closed&&!failed)warm();
    }
    @Override public synchronized void close(){
        closed=true;
        if(current!=null){current.closeIdle();current=null;}
    }
}
