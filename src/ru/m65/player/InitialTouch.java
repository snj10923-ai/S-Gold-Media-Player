package ru.m65.player.r53beta;

                                                                                      
final class InitialTouch {
    static final class Point {
        final float x, y;
        final boolean list;
        Point(float x, float y, boolean list) { this.x = x; this.y = y; this.list = list; }
    }

    private final float width, bottom, listTop, listBottom;
    private Point down;

    InitialTouch(float width, float bottom, float listTop, float listBottom) {
        this.width = width; this.bottom = bottom; this.listTop = listTop; this.listBottom = listBottom;
    }
    void begin(float x, float y, boolean allowList) {
        down = new Point(x, y, allowList && inList(x, y));
    }
    boolean active() { return down != null; }
    boolean isListGesture() { return down != null && down.list; }
    void cancel() { down = null; }
    Point finish(float x, float y) {
        Point p = down;
        cancel();
        if (p == null || !(p.x >= 0 && p.x <= width && p.y >= 0 && p.y < bottom)) return null;
        return !p.list ? p : inList(x, y) ? new Point(x, y, true) : null;
    }
    private boolean inList(float x, float y) {
        return x >= 0 && x <= width && y > listTop && y < listBottom;
    }
}
