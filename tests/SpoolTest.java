package ru.m65.player.r53beta;
import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
public class SpoolTest {
 static void check(boolean ok){if(!ok)throw new AssertionError();}
 public static void main(String[] args)throws Exception{
 byte[] pcm=Files.readAllBytes(Paths.get(args[0]));
 ExecutorService tasks=Executors.newSingleThreadExecutor();
 try(YamahaMidiPcmSpool spool=new YamahaMidiPcmSpool(new File(args[1]),Integer.parseInt(args[2]))){
  check(new File(args[1]).list().length==0);                                   
  spool.append(Arrays.copyOfRange(pcm,0,2560));
  check(!spool.awaitComplete(0,20,()->false));
  AtomicLong gen=new AtomicLong(1);
  Future<Boolean> stale=tasks.submit(()->spool.awaitComplete(0,800,()->gen.get()!=1));
  gen.incrementAndGet();check(!stale.get(400,TimeUnit.MILLISECONDS));
  for(int p=2560;p<pcm.length;p+=2560)spool.append(Arrays.copyOfRange(pcm,p,Math.min(p+2560,pcm.length)));
  check(!spool.awaitComplete(spool.frameAt(1000),20,()->false));
  spool.finish();
  check(spool.awaitComplete(spool.frameAt(1000),20,()->false));
  for(long ms:new long[]{250,1750,500,250}){
   long f=spool.frameAt(ms);
   ByteArrayOutputStream out=new ByteArrayOutputStream();
   byte[] b;
   while((b=spool.read(f,640))!=null){check(b.length>0);out.write(b);f+=b.length/4;}
   check(Arrays.equals(Arrays.copyOfRange(pcm,(int)spool.frameAt(ms)*4,pcm.length),out.toByteArray()));
  }
  check(!spool.awaitComplete(pcm.length/4,20,()->false));
 }
 try(YamahaMidiPcmSpool broken=new YamahaMidiPcmSpool(new File(args[1]),Integer.parseInt(args[2]))){
  broken.fail(new IOException("capture failed"));
  try{broken.awaitComplete(0,20,()->false);throw new AssertionError();}
  catch(IOException expected){check(expected.getMessage().equals("capture failed"));}
 }
 tasks.shutdownNow();
 System.out.println("Yamaha native PCM fixture: exact complete suffix, genuine EOF, forward/back/repeat, stale generation and error rejection PASS");
 }
}
