package ru.m65.player.r53beta;

import java.io.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

                                                                                      
final class YamahaWarmPool implements Closeable {
    interface Factory { YamahaWarmWorker create(Consumer<YamahaWarmWorker> opened) throws IOException; }
    private final Factory factory;
    private FutureTask<YamahaWarmWorker> pending;
    private YamahaWarmWorker current;
    private boolean enabled, closed, failed;
    YamahaWarmPool(Factory f){factory=f;}
    synchronized void warm(){
        if(closed||failed)return;enabled=true;
        if((current!=null&&current.alive())||pending!=null)return;
        pending=new FutureTask<>(()->{
            YamahaWarmWorker w=factory.create(opened -> {
                synchronized(this){if(closed||failed)opened.close();else current=opened;}
            });
            synchronized(this){if(closed||failed){w.close();throw new IOException("player closed");}current=w;}
            return w;
        });
        Thread t=new Thread(pending,"yamaha-prewarm");t.setDaemon(true);t.start();
    }
    YamahaWarmWorker acquire(BooleanSupplier stopped)throws IOException {
        FutureTask<YamahaWarmWorker> task;
        synchronized(this){if(!enabled||closed||failed)return null;
            if(current!=null&&current.alive()&&pending==null)return current;
            warm();task=pending;}
        if(task==null)return null;
        while(!stopped.getAsBoolean()){
            try{YamahaWarmWorker w=task.get(100,TimeUnit.MILLISECONDS);
                synchronized(this){if(pending==task)pending=null;if(closed)return null;}
                if(!w.alive())throw new IOException("warm process died");return w;
            }catch(TimeoutException e){continue;}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
            catch(ExecutionException e){synchronized(this){if(pending==task)pending=null;failed=true;}throw new IOException("prewarm failed",e.getCause());}
        }
        return null;
    }
    synchronized void disable(){failed=true;if(current!=null){current.close();current=null;}}
    synchronized void replenish(){if(current!=null&&!current.alive()){current=null;}if(enabled&&!closed&&!failed)warm();}
    @Override public synchronized void close(){closed=true;if(current!=null){current.closeIdle();current=null;}}
}
