package ru.m65.player.r53beta;

import java.util.Locale;

                                                                                  
final class NameJumpSearch {
    private NameJumpSearch() {}

    static int first(String[] names, String text) {
        if (names == null || text == null || text.isEmpty()) return -1;
        String query = text.toLowerCase(Locale.ROOT);
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < names.length; i++) {
                if (names[i] == null) continue;
                String name = names[i].toLowerCase(Locale.ROOT);
                if (pass == 0 && name.startsWith(query)) return i;
                if (pass == 1 && name.contains(query)) return i;
            }
        }
        return -1;
    }
}
