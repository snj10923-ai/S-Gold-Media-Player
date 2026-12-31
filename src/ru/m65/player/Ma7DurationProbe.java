package ru.m65.player.r53beta;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

                                                                                          
final class Ma7DurationProbe {
    private static final long TIMEOUT_MS = 12000;
    private Ma7DurationProbe() { }

    static int query(YamahaRuntimeCommand command, byte[] mmfd, BooleanSupplier cancelled) {
        Process process = null;
        try {
            process = YamahaRuntimeCommand.start(command.argv,command.environment,command.workingDirectory,true);
                                                                                         
            final Process guest = process;
            Thread feeder = new Thread(() -> {
                try (OutputStream out = guest.getOutputStream()) {
                    out.write(new byte[]{'O','P','E','N'});
                    int length = mmfd.length;
                    out.write(length);out.write(length >>> 8);out.write(length >>> 16);out.write(length >>> 24);
                    out.write(mmfd);out.flush();
                } catch (java.io.IOException ignored) { }
            }, "ma7-duration-feed");
            feeder.setDaemon(true);
            feeder.start();
            final ByteArrayOutputStream report = new ByteArrayOutputStream(1024);
            Thread reader = new Thread(() -> {
                try (InputStream in = guest.getInputStream()) {
                    byte[] buf = new byte[1024];int n;
                    while ((n=in.read(buf))>=0) {
                        if (report.size()<4096) report.write(buf,0,Math.min(n,4096-report.size()));
                    }
                } catch (java.io.IOException ignored) { }
            }, "ma7-duration-output");
            reader.setDaemon(true);reader.start();
            long deadline=System.nanoTime()+TIMEOUT_MS*1000000L;
            while (!cancelled.getAsBoolean() && System.nanoTime()<deadline) {
                if (process.waitFor(100,TimeUnit.MILLISECONDS)) break;
            }
            if (cancelled.getAsBoolean() || process.isAlive() || process.exitValue()!=0) return -1;
            reader.join(1000);
            String output = report.toString("US-ASCII");
            for (String line : output.split("\\r?\\n")) {
                if (line.startsWith("DURATION_MS ")) {
                    try { int value=Integer.parseInt(line.substring(12).trim());
                        return value>0 && value<=36000000 ? value : -1; }
                    catch (NumberFormatException ignored) { return -1; }
                }
            }
        } catch (Exception ignored) {
            if (ignored instanceof InterruptedException) Thread.currentThread().interrupt();
        } finally {
            if (process!=null) {
                process.destroy();
                try { if(!process.waitFor(150,TimeUnit.MILLISECONDS)) process.destroyForcibly(); }
                catch (InterruptedException e) { Thread.currentThread().interrupt();process.destroyForcibly(); }
            }
        }
        return -1;
    }
}
