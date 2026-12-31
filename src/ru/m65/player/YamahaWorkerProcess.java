package ru.m65.player.r53beta;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

                                                                                                      
final class YamahaWorkerProcess implements Closeable {
    static final int MAX_MMFD_BYTES = 16 * 1024 * 1024;
    private static final int MAX_DIAGNOSTIC_BYTES = 64 * 1024;
    private static final int DIAGNOSTIC_HEAD_BYTES = 8 * 1024;
    static final long PCM_HEADER_TIMEOUT_MS = 30000;
    static final long PCM_EOF_TIMEOUT_MS = 5000;
    private static final long PROCESS_EXIT_TIMEOUT_MS = 2000;

    private final Process process;
    private final java.util.function.Consumer<String> stageListener;
    private final InputStream stdout;
    private YamahaPcmStream pcm;
    private final ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
    private final ByteArrayOutputStream diagnosticTail = new ByteArrayOutputStream();
    private long diagnosticDropped;
    private final Thread feeder;
    private final Thread stderrReader;
    private volatile IOException inputFailure;
    private volatile boolean closed;
    private boolean streamOpened;
    private boolean finishing;
    private boolean finished;
    private Thread headerReader;

    static YamahaWorkerProcess start(List<String> command, byte[] mmfd) throws IOException {
        return start(command, mmfd, null);
    }

    static YamahaWorkerProcess start(List<String> command, byte[] mmfd, String workingDirectory) throws IOException {
        return start(command, null, mmfd, workingDirectory);
    }

    static YamahaWorkerProcess start(List<String> command, Map<String, String> environment,
                                     byte[] mmfd, String workingDirectory) throws IOException {
        return startInternal(command, environment, mmfd, workingDirectory, false, null);
    }

    static YamahaWorkerProcess startForMidi(List<String> command, Map<String, String> environment,
                                     byte[] smf, String workingDirectory) throws IOException {
        return startInternal(command, environment, smf, workingDirectory, true, null);
    }

    static YamahaWorkerProcess startProfiled(List<String> command, Map<String,String> environment,
            byte[] file, String directory, boolean midi, java.util.function.Consumer<String> listener) throws IOException {
        return startInternal(command, environment, file, directory, midi, listener);
    }

    private static YamahaWorkerProcess startInternal(List<String> command, Map<String, String> environment,
                                     byte[] mmfd, String workingDirectory, boolean midi, java.util.function.Consumer<String> listener) throws IOException {
        if (command == null || command.isEmpty()) throw new IllegalArgumentException("empty worker command");
        int min = midi ? 14 : 10;
        if (mmfd == null || mmfd.length < min || mmfd.length > MAX_MMFD_BYTES)
            throw new IOException((midi ? "SMF" : "MMFD") + " size is outside allowed bounds");
        if (mmfd[0] != 'M' || (midi ? (mmfd[1] != 'T' || mmfd[2] != 'h' || mmfd[3] != 'd')
                : (mmfd[1] != 'M' || mmfd[2] != 'M' || mmfd[3] != 'D')))
            throw new IOException(midi ? "input is not an SMF container" : "input is not an MMFD container");
        return new YamahaWorkerProcess(YamahaRuntimeCommand.start(command, environment, workingDirectory, false), mmfd.clone(), listener,null);
    }

    private YamahaWorkerProcess(Process process, final byte[] mmfd, java.util.function.Consumer<String> listener, String tracePath) {
        this.stageListener = listener;
        this.process = process;
        WineFileTrace.markProcessStart(tracePath, "MA5-one-shot");
        this.stdout = process.getInputStream();
        final OutputStream childInput = process.getOutputStream();
        feeder = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    childInput.write(mmfd);
                    childInput.flush();
                } catch (IOException e) {
                    inputFailure = e;
                } finally {
                    try { childInput.close(); } catch (IOException ignored) { }
                }
            }
        }, "yamaha-worker-input");
        stderrReader = new Thread(new Runnable() {
            @Override public void run() { drainStderr(process.getErrorStream(),tracePath); }
        }, "yamaha-worker-stderr");
        feeder.setDaemon(true);
        stderrReader.setDaemon(true);
        feeder.start();
        stderrReader.start();
    }

    YamahaPcmStream openPcm() throws IOException {
        return openPcm(PCM_HEADER_TIMEOUT_MS);
    }

    YamahaPcmStream openPcm(long timeoutMs) throws IOException {
        if (timeoutMs < 1) throw new IllegalArgumentException("YPCM header timeout must be positive");
        final java.util.concurrent.FutureTask<YamahaPcmStream> header =
                new java.util.concurrent.FutureTask<YamahaPcmStream>(new java.util.concurrent.Callable<YamahaPcmStream>() {
                    @Override public YamahaPcmStream call() throws Exception { return YamahaPcmStream.open(stdout); }
                });
        synchronized (this) {
            if (closed) throw new IOException("Yamaha worker is closed");
            if (streamOpened) throw new IllegalStateException("YPCM stream already opened");
            streamOpened = true;
            headerReader = new Thread(header, "yamaha-worker-header");
            headerReader.setDaemon(true);
            headerReader.start();
        }
        try {
            YamahaPcmStream parsed = header.get(timeoutMs, TimeUnit.MILLISECONDS);
            synchronized (this) {
                if (closed) throw new IOException("Yamaha worker stopped during YPCM startup");
                pcm = parsed;
            }
            return parsed;
        } catch (TimeoutException e) {
            String status = startupExit(false);
            abortStartup();
            throw withDiagnostics("timeout after " + timeoutMs
                    + " ms waiting for YPCM header; " + status, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            abortStartup();
            throw withDiagnostics("interrupted while waiting for YPCM header", null);
        } catch (java.util.concurrent.ExecutionException e) {
            String status = startupExit(true);
            abortStartup();
            Throwable cause = e.getCause();
            IOException io = cause instanceof IOException ? (IOException) cause
                    : new IOException(String.valueOf(cause), cause);
            throw withDiagnostics("invalid or missing YPCM header; " + status + "; " + io.getMessage(), io);
        }
    }

    private String startupExit(boolean waitBriefly) {
        Integer status = null;
        try { status = Integer.valueOf(process.exitValue()); }
        catch (IllegalThreadStateException running) {
            if (waitBriefly) status = waitForProcess(300);
        }
        return status == null ? "process still running before cleanup" : "exit=" + status;
    }

    private void abortStartup() {
        synchronized (this) { closed = true; }
        process.destroy();
        terminateProcessBounded();
        closeQuietly(stdout);
        closeQuietly(process.getOutputStream());
        if (headerReader != null) joinQuietly(headerReader);
        joinQuietly(feeder);
        joinQuietly(stderrReader);
    }

                                                                   
    int finish() throws IOException, InterruptedException {
        synchronized (this) {
            if (closed) throw new IOException("Yamaha worker was stopped before completion");
            if (finished || finishing) throw new IllegalStateException("Yamaha worker completion already requested");
            if (pcm == null || !pcm.ended()) throw new IOException("Yamaha YPCM end marker was not consumed");
            finishing = true;
        }
        try {
            final java.util.concurrent.FutureTask<Void> eof = new java.util.concurrent.FutureTask<Void>(
                    new java.util.concurrent.Callable<Void>() {
                        @Override public Void call() throws Exception { pcm.requireEndOfInput(); return null; }
                    });
            Thread eofReader = new Thread(eof, "yamaha-worker-eof");
            eofReader.setDaemon(true);
            eofReader.start();
            try { eof.get(PCM_EOF_TIMEOUT_MS, TimeUnit.MILLISECONDS); }
            catch (TimeoutException timeout) {
                process.destroy();
                closeQuietly(stdout);
                terminateProcessBounded();
                throw withDiagnostics("timeout after " + PCM_EOF_TIMEOUT_MS
                        + " ms waiting for YPCM stdout EOF", null);
            } catch (java.util.concurrent.ExecutionException failure) {
                Throwable cause = failure.getCause();
                IOException io = cause instanceof IOException ? (IOException) cause
                        : new IOException(String.valueOf(cause), cause);
                throw withDiagnostics("invalid YPCM stream termination", io);
            }
            feeder.join();
            Integer exit = waitForProcess(PROCESS_EXIT_TIMEOUT_MS);
            if (exit == null) {
                terminateProcessBounded();
                throw withDiagnostics("Worker emitted YPCM EOS but did not exit within "
                        + PROCESS_EXIT_TIMEOUT_MS + " ms", null);
            }
            int status = exit.intValue();
            stderrReader.join();
            synchronized (this) { finished = true; }
            if (inputFailure != null) throw withDiagnostics("failed to send complete MMFD input", inputFailure);
            if (status != 0) throw withDiagnostics("Yamaha worker exited with status " + status, null);
            return status;
        } finally {
            synchronized (this) { finishing = false; }
        }
    }

    String diagnosticText() {
        synchronized (diagnostics) {
            String omitted = diagnosticDropped == 0 ? "" : "\n[" + diagnosticDropped + " stderr bytes omitted]\n";
            try { return diagnostics.toString("UTF-8") + omitted + diagnosticTail.toString("UTF-8"); }
            catch (java.io.UnsupportedEncodingException impossible) { return diagnostics.toString() + omitted + diagnosticTail.toString(); }
        }
    }

    private IOException withDiagnostics(String message, IOException cause) {
        String text = diagnosticText();
        IOException out = new IOException(text.isEmpty() ? message : message + ": " + text, cause);
        return out;
    }

    private void drainStderr(InputStream in, String tracePath) {
        byte[] buf = new byte[1024];
        StringBuilder line = new StringBuilder();
        try {
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n == 0) continue;
                WineFileTrace.append(tracePath,buf,n);
                if (stageListener != null) for (int j=0;j<n;j++) {
                    int ch=buf[j]&255;
                    if (ch=='\n') {
                        String msg=line.toString().trim(); line.setLength(0);
                        if (msg.startsWith("YAMAHA_STAGE=") || msg.startsWith("EmuInitialize")
                                || msg.startsWith("MaSound_") || msg.startsWith("SMF:")) {
                            try { stageListener.accept(msg); } catch (RuntimeException ignored) { }
                        }
                    } else if (line.length()<512) line.append((char)ch);
                }
                synchronized (diagnostics) {
                    int keep = Math.min(n, DIAGNOSTIC_HEAD_BYTES - diagnostics.size());
                    if (keep > 0) diagnostics.write(buf, 0, keep);
                    if (n > keep) {
                        int limit = MAX_DIAGNOSTIC_BYTES - DIAGNOSTIC_HEAD_BYTES;
                        int drop = Math.max(0, diagnosticTail.size() + n - keep - limit);
                        if (drop > 0) {
                            byte[] old = diagnosticTail.toByteArray();
                            diagnosticTail.reset();
                            diagnosticTail.write(old, drop, old.length - drop);
                            diagnosticDropped += drop;
                        }
                        diagnosticTail.write(buf, keep, n - keep);
                    }
                }
            }
        } catch (IOException ignored) { }
        finally { try { in.close(); } catch (IOException ignored) { } }
    }

    @Override public void close() {
        synchronized (this) {
            if (closed || finished) return;
            closed = true;
        }
                                                                                                 
                                                                                                  
        process.destroy();
        closeQuietly(stdout);
        closeQuietly(process.getOutputStream());
        terminateProcessBounded();
        joinQuietly(feeder);
        joinQuietly(stderrReader);
    }

    private void terminateProcessBounded() {
        if (waitForProcess(PROCESS_EXIT_TIMEOUT_MS) != null) return;
        try { Process.class.getMethod("destroyForcibly").invoke(process); }
        catch (Throwable unavailable) { process.destroy(); }
        waitForProcess(PROCESS_EXIT_TIMEOUT_MS);
    }

    private Integer waitForProcess(long timeoutMs) {
        final java.util.concurrent.atomic.AtomicReference<Integer> status =
                new java.util.concurrent.atomic.AtomicReference<Integer>();
        Thread waiter = new Thread(new Runnable() {
            @Override public void run() {
                try { status.set(Integer.valueOf(process.waitFor())); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }, "yamaha-worker-reaper");
        waiter.setDaemon(true);
        waiter.start();
        try { waiter.join(timeoutMs); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return status.get();
    }

    private static void closeQuietly(Closeable c) { try { c.close(); } catch (IOException ignored) { } }
    private static void joinQuietly(Thread t) {
        try { t.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
