package ru.m65.player.r53beta;

                                                                                              
final class PlaylistPlaybackSelection {
    private PlaylistPlaybackSelection() { }
    static int highlightedRow(int current,int size) {
        return current>=0 && current<size ? current : -1;
    }
}
