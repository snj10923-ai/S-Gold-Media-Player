package ru.m65.player.r53beta;

                                                                                        
final class FooterArtwork {
    private FooterArtwork() { }
                                                                                 
    static boolean showPlay(boolean active,boolean preparing,boolean paused,
                            boolean transitioning,boolean sessionAlive) {
        return !active && !preparing && !paused && !transitioning && !sessionAlive;
    }
    static int glyph(int button,int repeatMode,boolean playAtStopPosition) {
        if(button==1 && playAtStopPosition)return 2;
        return button==2?3+repeatMode:button==3?2:button;
    }
    static boolean approved(int glyph) {return glyph>=0 && glyph<=3;}
    static boolean sideBar(int button) {return button==0 || button==3;}
}
