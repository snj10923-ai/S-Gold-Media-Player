package ru.m65.player.r53beta;
final class MidiEngineChoice {
    static final int DSP=0, MA5=1, MA7=2;
    private MidiEngineChoice() {}
    static int checked(int c){return c>=DSP&&c<=MA7?c:DSP;}
    static boolean usesYamaha(int c){return c==MA5||c==MA7;}
    static int move(int c,int dir){return Math.floorMod(checked(c)+(dir<0?-1:1),3);}
    static int migrate(boolean yamaha,boolean oldMmfMa7){return !yamaha?DSP:oldMmfMa7?MA7:MA5;}
    static boolean routeMa7(boolean midi,boolean mmf,int choice,boolean mmfMa7){
        return (midi && choice==MA7) || (mmf && mmfMa7);
    }
    static boolean sameYamahaRoute(boolean midi,boolean runningMa7,int choice,boolean mmfMa7){
        return midi ? choice==(runningMa7?MA7:MA5) : runningMa7==mmfMa7;
    }

                                                                                        
    static boolean freshRepeat(boolean midi,boolean mmf,boolean repeatOne){
        return repeatOne && (midi || mmf);
    }

    static String label(int c){return c==MA7?"Yamaha MA-7":c==MA5?"Yamaha MA-5":"TeakLite DSP";}
}
