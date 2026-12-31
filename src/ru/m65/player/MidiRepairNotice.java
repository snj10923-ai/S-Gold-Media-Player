package ru.m65.player.r53beta;
final class MidiRepairNotice {
    static final int HEADER=1, TRACK=2;
    private MidiRepairNotice() {}
    static String label(int flags) {
        switch(flags & (HEADER|TRACK)) {
            case HEADER: return "MTHD!";
            case TRACK: return "MTRK!";
            case HEADER|TRACK: return "MTHD! MTRK!";
            default: return null;
        }
    }
    static int restoredHeader(byte[] input, byte[] output) {
        return input!=output && input.length>=14 && output.length==input.length
                && input[0]==0 && input[1]=='T' && input[2]=='h' && input[3]=='d' && output[0]=='M' ? HEADER : 0;
    }
}
