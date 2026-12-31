package ru.m65.player.r53beta;

                                                                 
final class FolderTouchGate {
                                                                                   
    private static final int DOWN=0, UP=1, CANCEL=3;
    private boolean active;
    private boolean ignored;

    void interrupt() { if (active) ignored=true; }

    boolean consume(int action, boolean loading) {
        if (action==DOWN) {
            active=true;
            ignored=loading;
            return ignored;
        }
        if (loading && active) ignored=true;
        boolean eat=loading || ignored;
        if (action==UP || action==CANCEL) {
            active=false;
            ignored=false;
        }
        return eat;
    }
}
