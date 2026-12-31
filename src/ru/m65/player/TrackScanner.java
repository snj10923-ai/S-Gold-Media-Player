package ru.m65.player.r53beta;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

                                                                                          
final class TrackScanner {
    private TrackScanner() {}
    static final int UNKNOWN = 0, MIDI = 1, WAV = 2, AMR = 3, MMF = 4;
    static int format(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".mid") || n.endsWith(".midi") || n.endsWith(".kar") || n.endsWith(".smf")) return MIDI;
        if (n.endsWith(".wav")) return WAV;
        if (n.endsWith(".amr")) return AMR;
        if (n.endsWith(".mmf")) return MMF;
        return UNKNOWN;
    }
    static final class Result {
        final List<String> paths = new ArrayList<>();
        int unreadable, outside;
        boolean cancelled;
    }
    private static final Comparator<File> BY_NAME = new Comparator<File>() {
        public int compare(File a, File b) {
            int c = a.getName().compareToIgnoreCase(b.getName());
            return c != 0 ? c : a.getName().compareTo(b.getName());
        }
    };
    interface Progress {
        void onFound(int found);
    }
    static Result scan(List<String> selected) { return scan(selected, null); }
    static Result scan(List<String> selected, Progress progress) {
        Result result = new Result();
        Set<String> visitedDirs = new HashSet<>();
        Set<String> files = new LinkedHashSet<>();
        ArrayDeque<File> stack = new ArrayDeque<>();
        for (String path : selected) {
            if (Thread.currentThread().isInterrupted()) { result.cancelled = true; break; }
            final File boundary;
            try { boundary = new File(path).getCanonicalFile(); }
            catch (IOException | SecurityException e) { result.unreadable++; continue; }
            stack.clear();
            stack.push(boundary);
            while (!stack.isEmpty()) {
                if (Thread.currentThread().isInterrupted()) { result.cancelled = true; break; }
                File f = stack.pop();
                try {
                    File actual = f.getCanonicalFile();
                    String bp = boundary.getPath(), ap = actual.getPath();
                    if (!ap.equals(bp) && !ap.startsWith(bp.endsWith(File.separator) ? bp : bp + File.separator)) {
                        result.outside++; continue;
                    }
                    if (actual.isDirectory()) {
                        if (!visitedDirs.add(ap)) continue;
                        File[] entries = actual.listFiles();
                        if (entries == null) { result.unreadable++; continue; }
                        Arrays.sort(entries, BY_NAME);
                        for (int i = entries.length - 1; i >= 0; i--) stack.push(entries[i]);
                    } else if (format(f.getName()) != UNKNOWN) {
                        if (!actual.isFile() || !actual.canRead()) { result.unreadable++; continue; }
                        if (files.add(ap)) {
                            result.paths.add(actual.getAbsolutePath());
                            if (progress != null) progress.onFound(result.paths.size());
                        }
                    } else if (!actual.exists()) result.unreadable++;
                } catch (IOException | SecurityException e) { result.unreadable++; }
            }
            if (result.cancelled) break;
        }
        return result;
    }
}
