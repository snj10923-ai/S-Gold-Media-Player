package ru.m65.player.r53beta;
import java.io.*;
import java.util.Arrays;

public final class MidiCopiedFooterTest {
    private static void check(boolean test) {
        if (!test) throw new AssertionError();
    }
    private static byte[] join(byte[] a, byte[] b) throws IOException {
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        o.write(a); o.write(b);
        return o.toByteArray();
    }
    private static byte[] smf(byte[] text) throws IOException {
        byte[] notes={0,(byte)144,60,100,48,(byte)128,60,0,0,(byte)255,47,0};
        byte[] body=join(join(new byte[]{0,(byte)255,1,(byte)text.length},text),notes);
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        DataOutputStream d=new DataOutputStream(o);
        d.writeBytes("MThd"); d.writeInt(6); d.writeShort(0); d.writeShort(1); d.writeShort(48);
        d.writeBytes("MTrk"); d.writeInt(body.length); d.write(body);
        return o.toByteArray();
    }
    private static void reject(byte[] data) throws Exception {
        try {
            YamahaPlaybackDuration.forMidi(data);
            throw new AssertionError("invalid input accepted");
        } catch (IOException expected) {}
    }
    public static void main(String[] args) throws Exception {
        byte[] text="abcdefghijklmnop".getBytes("US-ASCII");
        byte[] clean=smf(text), appended=join(clean,text), same=appended.clone();
        check(YamahaPlaybackDuration.forMidi(clean).bytes==clean);
        YamahaPlaybackDuration.MidiInput repaired=YamahaPlaybackDuration.forMidi(appended);
        check(Arrays.equals(clean,repaired.bytes) && Arrays.equals(appended,same) && repaired.musicMs==500);
        byte[] different=text.clone(); different[4]='z';
        reject(join(clean,different));
        byte[] chunkLike="abcdefghMTrklmnop".getBytes("US-ASCII");
        reject(join(smf(chunkLike),chunkLike));
        System.out.println("MidiCopiedFooterTest PASS");
    }
}
