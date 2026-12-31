package ru.m65.player.r53beta;

                                                                         
final class BackgroundCatalog {
    static final int SURF = 0, SIEMENS = 1, MTB = 2, CUSTOM = 3, NATURE = 4;
                                                                     
    static final String[] FILES = {"bg_blue.png", "bg_white.png", "bg_bike.png", null, "bg_nature.png"};
    static final String[] NAMES = {"Nature", "Surf", "MTB", "Siemens Mobile", "Выбрать…"};
    private static final int[] ORDER = {NATURE, SURF, MTB, SIEMENS, CUSTOM};
    static int idAt(int row) { return ORDER[row]; }
    static int menuIndex(int id) {
        for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == id) return i;
        return -1;
    }
    private BackgroundCatalog() {}
}
