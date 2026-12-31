package ru.m65.player.r53beta;

import java.util.Locale;

                                                                                       
final class PlayerLayout {
    private PlayerLayout() { }

    static boolean isSampledName(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".wav") || n.endsWith(".amr");
    }

    static boolean showProgress(boolean active, boolean sampled, String selectedName) {
                                                                                          
                                                                                    
        return active ? sampled : isSampledName(selectedName);
    }

    static boolean showProgress(boolean active, boolean sampled, String selectedName, boolean yamahaSelected) {
        return active ? sampled : isSampledName(selectedName) || isYamahaName(selectedName)
                || (yamahaSelected && isMidiName(selectedName));
    }

    static boolean isMidiName(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".mid") || n.endsWith(".midi");
    }

    static boolean isYamahaName(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".mmf");
    }

    static int reelY(boolean sampled) {
                                                                         
                                                                        
        return sampled ? 44 : 58;
    }

    static String time(long ms) {
        long s = Math.max(0, ms) / 1000;
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    static String progressTime(long elapsed, long duration) {
        if (duration <= 0) return "0:00 / 0:00";
        return time(Math.min(elapsed, duration)) + " / " + time(duration);
    }
}
