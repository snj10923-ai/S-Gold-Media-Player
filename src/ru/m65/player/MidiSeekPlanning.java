package ru.m65.player.r53beta;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

                                                                              
final class MidiSeekPlanning {
    private final ExecutorService executor;
    private byte[] current;
    private boolean currentDsp;
    private Future<MidiSeekSlice.Plan> plan;
    MidiSeekPlanning(ExecutorService executor){this.executor=executor;}
    synchronized Future<MidiSeekSlice.Plan> prime(byte[] original) {
        return prime(original,false);
    }
    synchronized Future<MidiSeekSlice.Plan> prime(byte[] original,boolean dsp) {
        if(original==current&&currentDsp==dsp&&plan!=null)return plan;
        clear();
        current=original; currentDsp=dsp;
        plan=executor.submit(()->dsp?MidiSeekSlice.prepareDsp(original):MidiSeekSlice.prepare(original));
        return plan;
    }
    static MidiSeekSlice.Plan await(Future<MidiSeekSlice.Plan> future,long deadlineNs)
            throws InterruptedException, java.util.concurrent.ExecutionException,
                    java.util.concurrent.TimeoutException {
        return future.get(Math.max(0L,deadlineNs-System.nanoTime()),
                java.util.concurrent.TimeUnit.NANOSECONDS);
    }
    synchronized void clear() {
        if(plan!=null)plan.cancel(true);
        plan=null;current=null;
    }
}
