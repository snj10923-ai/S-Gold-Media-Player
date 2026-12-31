package ru.m65.player.r53beta;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import android.util.Log;

                                                                               
final class WineFileTrace {
    private WineFileTrace() {}
    private static final long MAX_BYTES = 4L * 1024 * 1024;
    private static boolean reportedFailure;

                                                                                     
                                                         
    static void markProcessStart(String path, String workerName) {
        if (path == null) return;
        byte[] header = ("# SGMP Wine +file capture active; worker=" + workerName
                + "; this records stderr from Wine, not Linux syscalls\n")
                .getBytes(StandardCharsets.UTF_8);
        append(path, header, header.length);
    }
    static synchronized void append(String path, byte[] data, int n) {
        if (path == null || n <= 0) return;
        try {
            File file = new File(path);
            if (file.length() >= MAX_BYTES) return;
            int count = (int)Math.min((long)n, MAX_BYTES - file.length());
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write(data, 0, count);
            }
        } catch (IOException | SecurityException error) {
            if (!reportedFailure) {
                reportedFailure = true;
                Log.e("SGMP-WineTrace", "Cannot write SGMP Wine diagnostic log; check storage permissions", error);
            }
        }
    }
}
