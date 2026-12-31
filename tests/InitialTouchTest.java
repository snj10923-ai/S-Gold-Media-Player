package ru.m65.player.r53beta;
final class InitialTouchTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError("initial touch"); }
    private static void expect(InitialTouch.Point p, float x, float y, boolean list) {
        check(p != null && p.x == x && p.y == y && p.list == list);
    }
    public static void main(String[] args) {
        InitialTouch t = new InitialTouch(132,208,18,158);
                                                                                                    
        t.begin(12,190,false); expect(t.finish(10,169),12,190,false);
        t.begin(70,80,false); expect(t.finish(70,103),70,80,false);
        t.begin(11,70,false); expect(t.finish(125,70),11,70,false);
                                                                       
        t.begin(110,165,true); expect(t.finish(70,50),110,165,false);
        t.begin(127,10,true); expect(t.finish(-14,230),127,10,false);
        t.begin(69,50,true); check(t.isListGesture()); expect(t.finish(76,51),76,51,true);
        t.begin(69,150,true); check(t.finish(80,166) == null);
        t.begin(-1,180,true); check(t.finish(100,190)==null);
        t.begin(115,190,false); t.cancel(); check(!t.active() && t.finish(115,190)==null);
        t.begin(110,190,false); check(t.finish(1,1)!=null && t.finish(1,1)==null);
        System.out.println("PASS: fixed button, menu and settings targets; list boundaries; cancel and duplicate release");
    }
}
