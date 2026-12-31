package ru.m65.player.r53beta;
public final class FooterArtworkTest {
    private static void yes(boolean condition){if(!condition)throw new AssertionError();}
    public static void main(String[] args) {
        for(int screen=0;screen<7;screen++){
            boolean settings=screen==5;
            yes(SettingsSelectorHit.footerKey(settings,49.5f,132)==1);
            for(boolean active:new boolean[]{false,true}){
                boolean play=FooterArtwork.showPlay(active,false,false,false,false);
                yes(FooterArtwork.glyph(0,0,play)==0 && FooterArtwork.sideBar(0));
                yes(FooterArtwork.glyph(3,0,play)==2 && FooterArtwork.sideBar(3));
                yes(FooterArtwork.glyph(1,0,play)==(!active?2:1));
                yes(!FooterArtwork.sideBar(1) && !FooterArtwork.sideBar(2));
                yes(FooterArtwork.approved(FooterArtwork.glyph(2,0,play)));
                for(int mode=1;mode<=3;mode++)
                    yes(!FooterArtwork.approved(FooterArtwork.glyph(2,mode,play)));
            }
        }
        yes(SettingsSelectorHit.footerKey(true,82.5f,132)==-1);
        yes(SettingsSelectorHit.footerKey(false,82.5f,132)==2);
        System.out.println("Shared FooterArtwork all seven screens, global colored Play, independent active routing: PASS");
    }
}
