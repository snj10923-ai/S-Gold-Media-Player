package ru.m65.player.r53beta;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.*;
public class MidiSeekPlanningTest {
    static void yes(boolean v){if(!v)throw new AssertionError();}
    public static void main(String[] a)throws Exception{
        byte[] source=Files.readAllBytes(Paths.get(a[0])), next=Files.readAllBytes(Paths.get(a[1]));
        ExecutorService executor=Executors.newSingleThreadExecutor();
        CountDownLatch hold=new CountDownLatch(1);
        try{
            executor.submit(()->{try{hold.await();}catch(InterruptedException ignored){}});
            MidiSeekPlanning planning=new MidiSeekPlanning(executor);
            Future<MidiSeekSlice.Plan> pending=planning.prime(source);
            yes(pending==planning.prime(source));
            long start=System.nanoTime();
            try{
                MidiSeekPlanning.await(pending,start+TimeUnit.MILLISECONDS.toNanos(600));
                throw new AssertionError();
            }catch(TimeoutException expected){}
            long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
            yes(elapsed>=550 && elapsed<1200 && !pending.isCancelled() && !pending.isDone());
            System.out.println("Bounded wait: "+elapsed+" ms; map may still finish");
            Future<MidiSeekSlice.Plan> future=planning.prime(next);
            yes(pending.isCancelled() && future!=pending);
            hold.countDown();
            future.get(3,TimeUnit.SECONDS);
            long before=System.nanoTime();
            MidiSeekSlice.Plan plan=planning.prime(source).get(3,TimeUnit.SECONDS);
            long ready=System.nanoTime();
            MidiSeekSlice.Result f=plan.at(10000);
            long first=System.nanoTime();
            plan.at(90000);
            MidiSeekSlice.Result b=plan.at(10000);
            yes(Arrays.equals(f.bytes,b.bytes));
            yes(Arrays.equals(f.bytes,MidiSeekSlice.at(source,10000).bytes));
            yes(source.length>0);
            System.out.printf("Actual-file plan+queue %.2f ms, first slice %.2f ms; forward/back exact%n",
                      (ready-before)/1e6,(first-ready)/1e6);
            planning.clear();
        }finally{hold.countDown();executor.shutdownNow();}
    }
}
