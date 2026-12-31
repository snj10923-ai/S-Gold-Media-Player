package ru.m65.player.r53beta;
import java.util.Objects;
public class RepairNoticeLinesTest {
 static void pair(String midi,String mmf,String bottom,String above) {
  if(!Objects.equals(bottom,RepairNoticeLines.bottom(midi,mmf))
    || !Objects.equals(above,RepairNoticeLines.above(midi,mmf)))throw new AssertionError();
 }
 public static void main(String[] args) {
  pair(null,null,null,null);
  pair(null,"CRC!","CRC!",null);
  pair(null,"ATR!","ATR!",null);
  pair(null,"ATR+CRC","CRC!","ATR!");
  pair("MTHD!",null,"MTHD!",null);
  pair("MTRK!",null,"MTRK!",null);
  pair("MTHD! MTRK!",null,"MTHD!","MTRK!");
  System.out.println("Repair labels stack and legacy positions: PASS");
 }
}
