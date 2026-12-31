package ru.m65.player.r53beta;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

                                                                                                  
final class Ma7Selector5WorkerProcess implements Closeable {
    private static final long HEADER_TIMEOUT_MS = 45000;
    private static final long EXIT_TIMEOUT_MS = 5000;
    private final Process process;
    private final InputStream stdout;
    private final OutputStream stdin;
    private final Object stdinLock = new Object();
    private final ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
    private final Thread feeder;
    private final Thread stderrReader;
    private volatile IOException inputFailure;
    private volatile YamahaPcmStream pcm;
    private volatile boolean stopSent;
    private volatile boolean finished;
    private volatile boolean closed;

    static Ma7Selector5WorkerProcess start(List<String> argv, Map<String,String> environment,
                                           byte[] mmfd, String workingDirectory) throws IOException {
        if (argv == null || argv.isEmpty()) throw new IllegalArgumentException("empty MA-7 worker command");
        if (mmfd == null || mmfd.length < 10 || mmfd.length > YamahaWorkerProcess.MAX_MMFD_BYTES
                || mmfd[0] != 'M' || mmfd[1] != 'M' || mmfd[2] != 'M' || mmfd[3] != 'D')
            throw new IOException("invalid MA-7 MMFD input");
        return new Ma7Selector5WorkerProcess(YamahaRuntimeCommand.start(argv,environment,workingDirectory,false), mmfd.clone());
    }

    private Ma7Selector5WorkerProcess(Process process, final byte[] mmfd) {
        this.process = process;
        this.stdout = process.getInputStream();
        this.stdin = process.getOutputStream();
        feeder = new Thread(() -> {
            try {
                synchronized (stdinLock) {
                    stdin.write(new byte[]{'O','P','E','N'});
                    writeLe32(stdin, mmfd.length);
                    stdin.write(mmfd);
                    stdin.flush();
                }
            } catch (IOException e) { inputFailure = e; }
        }, "ma7-selector5-input");
        stderrReader = new Thread(() -> drainStderr(process.getErrorStream()), "ma7-selector5-stderr");
        feeder.setDaemon(true);
        stderrReader.setDaemon(true);
        feeder.start();
        stderrReader.start();
    }

    YamahaPcmStream openPcm() throws IOException {
        FutureTask<YamahaPcmStream> header = new FutureTask<>(() -> YamahaPcmStream.open(stdout, 48000));
        Thread reader = new Thread(header, "ma7-selector5-header");
        reader.setDaemon(true);
        reader.start();
        try {
            pcm = header.get(HEADER_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            return pcm;
        } catch (TimeoutException e) {
            requestStop();
            terminate();
            throw withDiagnostics("timed out waiting for MA-7 48 kHz PCM header", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            requestStop();
            terminate();
            throw withDiagnostics("interrupted waiting for MA-7 PCM header", e);
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            throw withDiagnostics("MA-7 worker did not produce a valid 48 kHz PCM header",
                    cause instanceof IOException ? (IOException) cause : new IOException(String.valueOf(cause), cause));
        }
    }

    void requestStop() {
        if (stopSent || closed || finished) return;
        synchronized (stdinLock) {
            if (stopSent || closed || finished) return;
            try { stdin.write(new byte[]{'S','T','O','P'}); stdin.flush(); stopSent = true; }
            catch (IOException ignored) { stopSent = true; }
        }
    }

    void finish() throws IOException, InterruptedException {
        YamahaPcmStream stream = pcm;
        if (stream == null || !stream.ended()) throw new IOException("MA-7 YPCM end marker was not consumed");
        stream.requireEndOfInput();
        feeder.join();
        long deadline = System.nanoTime() + EXIT_TIMEOUT_MS * 1000000L;
        Integer exit = null;
        while (System.nanoTime() < deadline) {
            try { exit = Integer.valueOf(process.exitValue()); break; }
            catch (IllegalThreadStateException running) {
                try { Thread.sleep(20); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw e; }
            }
        }
        if (exit == null) {
            terminate();
            throw withDiagnostics("MA-7 worker did not exit after PCM EOS", null);
        }
        try { stderrReader.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw e; }
        if (inputFailure != null) throw withDiagnostics("incomplete MMFD transfer", inputFailure);
        if (exit.intValue() != 0) throw withDiagnostics("MA-7 worker exit=" + exit, null);
        finished = true;
    }

    String diagnosticText() {
        synchronized (diagnostics) {
            try { return diagnostics.toString("UTF-8"); }
            catch (java.io.UnsupportedEncodingException impossible) { return diagnostics.toString(); }
        }
    }

    private IOException withDiagnostics(String message, Throwable cause) {
        String text = diagnosticText();
        return new IOException(text.isEmpty() ? message : message + ":\n" + text, cause);
    }

    private void drainStderr(InputStream input) {
        byte[] buffer = new byte[2048];
        try {
            int n;
            while ((n = input.read(buffer)) >= 0) {
                synchronized (diagnostics) {
                    int keep = Math.min(n, 65536 - diagnostics.size());
                    if (keep > 0) diagnostics.write(buffer, 0, keep);
                }
            }
        } catch (IOException ignored) { }
        finally { try { input.close(); } catch (IOException ignored) { } }
    }

    private static void writeLe32(OutputStream output, int value) throws IOException {
        output.write(value); output.write(value >>> 8); output.write(value >>> 16); output.write(value >>> 24);
    }

    private void terminate() {
        closed = true;
        process.destroy();
        boolean exited = false;
        try { exited = process.waitFor(1500, TimeUnit.MILLISECONDS); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        catch (Throwable unavailable) { }
        if (!exited) {
            try { Process.class.getMethod("destroyForcibly").invoke(process); } catch (Throwable ignored) { }
        }
        try { stdout.close(); } catch (IOException ignored) { }
        try { stdin.close(); } catch (IOException ignored) { }
    }

    @Override public void close() {
        if (finished || closed) return;
        requestStop();
                                                                                              
        terminate();
    }
}
