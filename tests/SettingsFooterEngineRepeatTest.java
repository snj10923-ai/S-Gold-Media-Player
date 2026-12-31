package ru.m65.player.r53beta;
public final class SettingsFooterEngineRepeatTest {
    static void yes(boolean condition) {if(!condition)throw new AssertionError();}
    public static void main(String[] args) {
        yes(SettingsSelectorHit.footerKey(true,16.5f,132)==0);
        yes(SettingsSelectorHit.footerKey(true,49.5f,132)==1);
        yes(SettingsSelectorHit.footerKey(true,82.5f,132)==-1);
        yes(SettingsSelectorHit.footerKey(true,115.5f,132)==3);
        yes(SettingsSelectorHit.footerKey(false,82.5f,132)==2);
        yes(SettingsSelectorHit.footerKey(true,Float.NaN,132)==-1);
        yes(SettingsSelectorHit.footerKey(true,-1,132)==-1);
        yes(SettingsSelectorHit.footerKey(true,132,132)==3);
        yes(FooterArtwork.showPlay(false,false,false,false,false));
        yes(!FooterArtwork.showPlay(true,false,false,false,false));
        yes(!FooterArtwork.showPlay(false,true,false,false,false));
        yes(!FooterArtwork.showPlay(false,false,true,false,false));
        yes(!FooterArtwork.showPlay(false,false,false,true,false));
        yes(!FooterArtwork.showPlay(false,false,false,false,true));
        yes(!SettingsSelectorHit.selectedTrack(-1,5));
        yes(!SettingsSelectorHit.selectedTrack(0,0));
        yes(SettingsSelectorHit.selectedTrack(2,3));
        yes(MidiEngineChoice.freshRepeat(true,false,true));
        yes(MidiEngineChoice.sameYamahaRoute(true,false,MidiEngineChoice.MA5,true));
        yes(!MidiEngineChoice.sameYamahaRoute(true,false,MidiEngineChoice.DSP,false));
        yes(MidiEngineChoice.sameYamahaRoute(false,true,MidiEngineChoice.DSP,true));
        yes(!MidiEngineChoice.sameYamahaRoute(false,true,MidiEngineChoice.MA7,false));
        yes(MidiEngineChoice.freshRepeat(false,true,true));
        yes(!MidiEngineChoice.freshRepeat(true,false,false));
        yes(!MidiEngineChoice.freshRepeat(false,false,true));
        int selector=MidiEngineChoice.DSP;
        int running=selector;
        selector=MidiEngineChoice.move(selector,1);
        yes(running==MidiEngineChoice.DSP && selector==MidiEngineChoice.MA5);
        selector=MidiEngineChoice.move(selector,1);
        yes(MidiEngineChoice.routeMa7(true,false,selector,false));
        yes(MidiEngineChoice.routeMa7(false,true,MidiEngineChoice.DSP,true));
        System.out.println("Existing Settings Previous/Stop/Next; fresh MIDI/MMF repeat route: PASS");
    }
}
