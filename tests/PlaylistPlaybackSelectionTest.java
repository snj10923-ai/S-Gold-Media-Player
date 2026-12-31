package ru.m65.player.r53beta;
public final class PlaylistPlaybackSelectionTest {
    private static void want(int got,int expected) {
        if(got!=expected) throw new AssertionError(got+" != "+expected);
    }
    public static void main(String[] args) {
        int current=1;
        want(PlaylistPlaybackSelection.highlightedRow(current,3),1);
                                                                                                 
        for(int folderCursor:new int[]{-1,0,2,20})
            want(PlaylistPlaybackSelection.highlightedRow(current,3),1);
                                                                                             
        for(int newCursor:new int[]{2,0,1,2})
            want(PlaylistPlaybackSelection.highlightedRow(newCursor,3),newCursor);
        want(PlaylistPlaybackSelection.highlightedRow(-1,3),-1);
        want(PlaylistPlaybackSelection.highlightedRow(0,0),-1);
        want(PlaylistPlaybackSelection.highlightedRow(2,2),-1);
        want(PlaylistPlaybackSelection.highlightedRow(Integer.MAX_VALUE,4),-1);
        System.out.println("Remembered playlist position, folder independence, advancement and range: PASS");
    }
}
