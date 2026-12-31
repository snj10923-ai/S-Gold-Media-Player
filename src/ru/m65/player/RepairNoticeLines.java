package ru.m65.player.r53beta;
final class RepairNoticeLines {
    private RepairNoticeLines() {}
    static String bottom(String midi, String mmf) {
        if (midi!=null) return "MTHD! MTRK!".equals(midi) ? "MTHD!" : midi;
        return "ATR+CRC".equals(mmf) ? "CRC!" : mmf;
    }
    static String above(String midi, String mmf) {
        if (midi!=null) return "MTHD! MTRK!".equals(midi) ? "MTRK!" : null;
        return "ATR+CRC".equals(mmf) ? "ATR!" : null;
    }
}
