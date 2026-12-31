package ru.m65.player.r53beta;

import java.io.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

                                                                            
final class YamahaMp3Export {
    private static final long MAX_RENDER_MS = 60L*60*1000;
    static void render(MainActivity act, byte[] input, File target, boolean midi, boolean ma7,
                       BooleanSupplier cancel, LongConsumer progress) throws Exception {
        check(cancel);
        final MmfCommandTail.Plan tail = midi || YamahaPlaybackDuration.hasOldTailRule(input)
                ? null : MmfCommandTail.analyze(input);
        final byte[] candidate=tail==null?input:tail.bytes;
        final YamahaPlaybackDuration.PlaybackInput mmf=midi?null:(ma7
                ?YamahaPlaybackDuration.forMa7(candidate)
                :tail==null?YamahaPlaybackDuration.forMa5Playback(input)
                :YamahaPlaybackDuration.forMa5CommandTail(tail));
        final YamahaPlaybackDuration.MidiInput smf=midi&&!ma7?YamahaPlaybackDuration.forMidi(input):null;
        byte[] score=midi?(ma7?input:smf.bytes):ma7
                ?YamahaPlaybackDuration.prepareTerminalMmfForMa7(mmf)
                :YamahaPlaybackDuration.prepareTerminalMmfForMa5(candidate,mmf);
        int blocks=midi?(ma7?1:(smf.musicMs+2019)/20):mmf.blocks;
        for(int attempt=0;;attempt++){
            try {
                if(ma7)renderMa7(act,score,target,midi,cancel,progress);
                else renderMa5(act,score,target,midi,blocks,tail!=null,cancel,progress);
                return;
            }catch(OpenFailure e){
                check(cancel);
                byte[] retry=midi||attempt!=0?null:Playback.terminalMmfRetry(score,e);
                if(retry==null)throw e;
                score=retry;
            }
        }
    }
    private static void check(BooleanSupplier cancel)throws InterruptedIOException {
        if(cancel.getAsBoolean())throw new InterruptedIOException("cancelled");
    }
    private static final class OpenFailure extends IOException {
        OpenFailure(IOException e){super(e.getMessage(),e);}
    }
                                                                                
                                                                                    
    private static final class Guard implements AutoCloseable {
        private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor(r->{
            Thread t=new Thread(r,"yamaha-export-watchdog");t.setDaemon(true);return t;
        });
        private long deadline;
        private boolean disarmed, killed;
        Guard(BooleanSupplier cancel,Runnable kill) {
            touch();
            timer.scheduleWithFixedDelay(()->{
                synchronized(this){
                    if(!disarmed&&!killed&&(cancel.getAsBoolean()||System.nanoTime()-deadline>=0)){
                        killed=true;kill.run();
                    }
                }
            },100,100,TimeUnit.MILLISECONDS);
        }
        synchronized void touch(){deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);}
        synchronized void verify()throws IOException{if(killed)throw new IOException("export cancelled or worker timeout");}
        @Override public synchronized void close(){disarmed=true;timer.shutdownNow();}
    }
    private static final class PcmWriter {
        final YamahaMp3Encoder encoder;
        final RandomAccessFile out;
        final int rate;
        final long estimate;
        final LongConsumer progress;
        final RingtoneGapScan gap;
        long frames;
        PcmWriter(YamahaMp3Encoder e,RandomAccessFile o,int rate,long estimate,boolean midi,LongConsumer progress){
            encoder=e;out=o;this.rate=rate;this.estimate=Math.max(1,estimate);
            this.progress=progress;gap=midi?null:new RingtoneGapScan(rate);
        }
                                                                                        
        boolean block(byte[] b)throws IOException{
            if(b.length==0||(b.length&3)!=0||b.length>YamahaPcmStream.MAX_BLOCK_FRAMES*4)
                throw new IOException("invalid export PCM block");
            if(gap!=null){gap.consume(b);if(gap.detectedEnd()>=0)return false;}
            if(frames+b.length/4>MAX_RENDER_MS*rate/1000)throw new IOException("export PCM safety limit");
            encoder.encode(b,out);frames+=b.length/4;
            progress.accept(Math.min(99,frames*100/estimate));return true;
        }
        void finish()throws IOException{
            if(frames==0)throw new IOException("empty Yamaha PCM");
            encoder.finish(out);
        }
    }
    private static void renderMa5(MainActivity act,byte[] score,File target,boolean midi,int blocks,
                                  boolean fixed,BooleanSupplier cancel,LongConsumer progress)throws Exception{
        YamahaWarmWorker worker=null;
        YamahaWarmWorker.Session session=null;
        YamahaWorkerProcess cold=null;
        Guard guard=null;
        YamahaStartupProfile profile=new YamahaStartupProfile(act,midi?"MIDI_MP3_EXPORT":"MMF_MP3_EXPORT",act.audioBufferMs);
        try(YamahaMp3Encoder encoder=new YamahaMp3Encoder(32000);
            RandomAccessFile out=new RandomAccessFile(target,"rw")){
            out.setLength(0);
            YamahaPcmStream pcm=null;
            try{
                worker=act.playback.acquireYamahaForExport(cancel);
                check(cancel);
                if(worker!=null){
                    final YamahaWarmWorker w=worker;
                    guard=new Guard(cancel,w::close);
                    session=!midi&&!fixed?w.beginAdaptiveMmf(score,blocks,profile::mark)
                            :w.begin(score,blocks,midi,profile::mark);
                }
            }catch(IOException e){
                if(guard!=null){guard.close();guard=null;}
                if(worker!=null){worker.close();worker=null;}
                check(cancel);
                if(!midi&&Playback.terminalMmfRetry(score,e)!=null)throw new OpenFailure(e);
            }
            if(session==null){
                check(cancel);
                YamahaRuntimeInstaller.ensureInstalled(act);
                if(midi)YamahaRuntimeInstaller.ensureMidiWorker(act);
                YamahaRuntimeCommand cmd=midi?YamahaRuntimeCommand.createForMidi(act.getFilesDir())
                        :YamahaRuntimeCommand.createForMmf(act.getFilesDir(),blocks);
                for(int attempt=0;;attempt++){
                    try{
                        cold=YamahaWorkerProcess.startProfiled(cmd.argv,cmd.environment,score,cmd.workingDirectory,midi,profile::mark);
                        final YamahaWorkerProcess w=cold;
                        guard=new Guard(cancel,w::close);
                        pcm=cold.openPcm();
                        break;
                    }catch(IOException e){
                        if(guard!=null){guard.close();guard=null;}
                        if(cold!=null){cold.close();cold=null;}
                        check(cancel);
                        if((!midi&&Playback.terminalMmfRetry(score,e)!=null)||attempt!=0
                                ||"0".equals(cmd.environment.get("BOX64_DYNAREC")))throw new OpenFailure(e);
                        cmd=cmd.interpreterDiagnostic();
                    }
                }
            }
            long estimate=(long)(session==null?blocks:session.plannedBlocks)*640;
            PcmWriter writer=new PcmWriter(encoder,out,32000,estimate,midi,progress);
            boolean gap=false;
            while(true){
                check(cancel);guard.touch();
                byte[] b=session!=null?session.readBlock():pcm.readBlock();
                if(b==null)break;
                if(!writer.block(b)){gap=true;break;}
            }
            check(cancel);guard.verify();guard.touch();
            if(gap){
                if(session!=null){session.close();if(!session.ended())worker.close();}
                else cold.close();
            }else if(session!=null){
                if(!session.ended())throw new IOException("missing MA-5 ready marker");
            }else cold.finish();
            check(cancel);guard.verify();writer.finish();
        }finally{
            if(guard!=null)guard.close();
            if(session!=null)session.close();
            if(worker!=null&&session==null)worker.close();
            if(cold!=null)cold.close();
            act.playback.replenishYamahaAfterExport();profile.publish();
        }
    }
                                                                                         
    static void captureMa5Midi(MainActivity act,byte[] score,YamahaMidiPcmSpool out,
                               BooleanSupplier cancel)throws IOException {
        if(out.rate!=32000)throw new IOException("MA-5 PCM spool must use 32000 Hz");
        YamahaWorkerProcess worker=null;
        Guard guard=null;
        YamahaStartupProfile profile=new YamahaStartupProfile(act,"MIDI_SEEK_CAPTURE",act.audioBufferMs);
        try {
            check(cancel);
            YamahaPlaybackDuration.MidiInput midi=YamahaPlaybackDuration.forMidi(score);
            YamahaRuntimeInstaller.ensureInstalled(act);
            YamahaRuntimeInstaller.ensureMidiWorker(act);
            check(cancel);
            YamahaRuntimeCommand cmd=YamahaRuntimeCommand.createForMidi(act.getFilesDir());
            worker=YamahaWorkerProcess.startProfiled(cmd.argv,cmd.environment,midi.bytes,cmd.workingDirectory,true,profile::mark);
            final YamahaWorkerProcess capture=worker;
            guard=new Guard(cancel,capture::close);
            YamahaPcmStream pcm=worker.openPcm();
            while(true){
                check(cancel);guard.touch();
                byte[] b=pcm.readBlock();
                if(b==null)break;
                out.append(b);
            }
            check(cancel);guard.verify();
            if(!pcm.ended())throw new IOException("missing MA-5 capture end marker");
            try{worker.finish();}catch(InterruptedException interrupted){
                Thread.currentThread().interrupt();throw new InterruptedIOException("MA-5 capture interrupted");
            }
            check(cancel);guard.verify();out.finish();
        }catch(IOException e){out.fail(e);throw e;}
        finally{
            if(guard!=null)guard.close();
            if(worker!=null)worker.close();
        }
    }
                                                                                           
    static void captureMa7Midi(MainActivity act,byte[] score,YamahaMidiPcmSpool out,
                               BooleanSupplier cancel)throws IOException {
        if(out.rate!=48000)throw new IOException("MA-7 PCM spool must use 48000 Hz");
        Ma7WarmWorkerProcess worker=null;
        Ma7WarmWorkerProcess.Session session=null;
        Guard guard=null;
        try {
            check(cancel);
                                                                                 
                                                             
            YamahaRuntimeInstaller.ensureMa7Worker(act);
            check(cancel);
            YamahaRuntimeCommand command=YamahaRuntimeCommand.createMa7Persistent(act.getFilesDir())
                    .tunedMa7Startup();
            worker=Ma7WarmWorkerProcess.start(command.argv,command.environment,command.workingDirectory);
            check(cancel);
            final Ma7WarmWorkerProcess capture=worker;
            guard=new Guard(cancel,capture::close);
            session=worker.begin(YamahaPlaybackDuration.ma7MidiPlaybackBytes(score),true);
            while(true){
                check(cancel);guard.touch();
                byte[] b=session.pcm.readBlock();
                if(b==null)break;
                out.append(b);
            }
            check(cancel);guard.verify();
            if(!session.pcm.ended())throw new IOException("missing MA-7 capture end marker");
            out.finish();
            try{session.finish();}catch(IOException cleanup){worker.close();}
        }catch(IOException e){out.fail(e);throw e;}
        finally{
            if(guard!=null)guard.close();
            if(worker!=null)worker.close();
        }
    }
    private static void renderMa7(MainActivity act,byte[] score,File target,boolean midi,
                                  BooleanSupplier cancel,LongConsumer progress)throws Exception{
        Ma7WarmWorkerProcess worker=null;
        Ma7WarmWorkerProcess.Session session=null;
        Guard guard=null;
        try(YamahaMp3Encoder encoder=new YamahaMp3Encoder(48000);
            RandomAccessFile out=new RandomAccessFile(target,"rw")){
            out.setLength(0);check(cancel);
            worker=act.playback.acquireMa7ForExport(cancel);
            check(cancel);
            if(worker==null)throw new IOException("MA-7 worker unavailable");
            final Ma7WarmWorkerProcess w=worker;
            guard=new Guard(cancel,w::close);
            try{session=worker.begin(score,midi);}catch(IOException e){throw new OpenFailure(e);}
                                                                 
            long estimate=session.durationMs>0?(long)session.durationMs*48:48000L*60;
            PcmWriter writer=new PcmWriter(encoder,out,48000,estimate,midi,progress);
            boolean gap=false;
            while(true){
                check(cancel);guard.touch();
                byte[] b=session.pcm.readBlock();
                if(b==null)break;
                if(!writer.block(b)){gap=true;break;}
            }
            check(cancel);guard.verify();guard.touch();
            if(gap){
                worker.requestStop();
                try{session.drainAfterGapStop();session.finishAfterManualStop();}
                catch(IOException cleanup){worker.close();}
            }else{
                if(!session.pcm.ended())throw new IOException("missing MA-7 PCM end marker");
                                                                               
                                                                      
                try{session.finish();}catch(IOException cleanup){worker.close();}
            }
            check(cancel);guard.verify();writer.finish();
        }finally{
            if(guard!=null)guard.close();
            if(worker!=null&&(session==null||!session.ended()))worker.close();
            act.playback.replenishMa7AfterExport();
        }
    }
}
