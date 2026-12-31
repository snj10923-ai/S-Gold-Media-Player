package ru.m65.player.r53beta;
public final class MidiTimelineTest {
    private static void eq(long a, long b) { if (a != b) throw new AssertionError(a+" != "+b); }
    private static void yes(boolean a) { if (!a) throw new AssertionError(); }
    public static void main(String[] args) {
        eq(MidiTimeline.target(17, 60000), 0);
        eq(MidiTimeline.target(65.5f, 60000), 30000);
        eq(MidiTimeline.target(114, 60000), 60000);
        eq(MidiTimeline.target(-4, 60000), 0);
        eq(MidiTimeline.target(132, 60000), 60000);
        yes(MidiTimeline.hit(65.5f, 109) && !MidiTimeline.hit(65.5f, 118));
        eq(MidiTimeline.position(30000, 1000, 60000), 31000);
        eq(MidiTimeline.position(12000, 1000, 60000), 13000);
        eq(MidiTimeline.position(59000, 3000, 60000), 60000);
        eq(MidiTimeline.position(Long.MAX_VALUE-4, Long.MAX_VALUE, 0), Long.MAX_VALUE);
        SampledProgress p = SampledProgress.midiClock(30000,1000,60000);
        eq(p.elapsedMs,31000); eq(p.durationMs,60000);
        yes(Math.abs(p.fraction-31f/60f)<1e-6 && p.displayTime().equals("0:31 / 1:00"));
        p = SampledProgress.midiClock(59000,3000,60000);
        yes(p.fraction==1f && p.displayTime().equals("1:00 / 1:00"));
        p = p.stopped();
        eq(p.elapsedMs,0); eq(p.durationMs,60000);
        System.out.println("MIDI timeline and scrub geometry: PASS");
    }
}
