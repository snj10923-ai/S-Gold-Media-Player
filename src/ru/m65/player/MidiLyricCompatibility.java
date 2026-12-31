package ru.m65.player.r53beta;

                                                                                     
final class MidiLyricCompatibility {
    private MidiLyricCompatibility() {}

    static int afterLyric(int preceding, int priorLyricNote, int length) {
        if (length <= 0) return 0;
        int kind = preceding & 0xf0;
        return kind == 0x80 || kind == 0x90 ? preceding : priorLyricNote;
    }

                                                                                            
    static int afterLegacyText(int preceding, byte[] bytes, int from, int end) {
        int kind=preceding & 0xF0;
        if (end-from==2 && bytes[from]=='%' && (bytes[from+1]=='+' || bytes[from+1]=='-')
                && (kind==0x80 || kind==0x90)) return preceding;
        if (kind==0xB0 && (asciiLabel(bytes,from,end,"Reset Pan")
                || asciiLabel(bytes,from,end,"Reset Volume")
                || asciiLabel(bytes,from,end,"Reset Expression"))) return preceding;
        return 0;
    }

    private static boolean asciiLabel(byte[] bytes,int from,int end,String label) {
        if(end-from<label.length()||end-from>24)return false;
        for(int i=0;i<label.length();i++)if(bytes[from+i]!=label.charAt(i))return false;
        for(int i=from+label.length();i<end;i++)if(bytes[i]!=0)return false;
        return true;
    }

    static boolean canResume(byte[] bytes, int position, int end, int note) {
        return note != 0 && position + 1 < end
                && (bytes[position] & 0x80) == 0 && (bytes[position+1] & 0x80) == 0;
    }
}
