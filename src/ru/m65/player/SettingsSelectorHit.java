package ru.m65.player.r53beta;

                                                                                      
final class SettingsSelectorHit {
    private SettingsSelectorHit() {}
    static int footerKey(boolean settings,float x,float width) {
        if(width<=0 || !(x>=0 && x<=width))return -1;
        int key=Math.min(3,(int)(x/(width/4)));
        return settings&&key==2?-1:key;
    }

    static boolean selectedTrack(int current,int size){return current>=0 && current<size;}

    static int row(float y,float first,float step) {
        float index=(y-first+step/2)/step;
        if(!(index>=0 && index<6))return -1;
        return (int)index;
    }
    static int direction(int row,float x) {
        if(row<0||row>5)return 0;
        float leftStart=row<3?36f:71f;
        float leftEnd=row<3?59f:91f;
        if(x>=leftStart && x<=leftEnd)return -1;
        if(x>=105f && x<=129f)return 1;
        return 0;
    }
}
