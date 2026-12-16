package com.st.deckpilot.render;

import java.awt.Color;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class Themes {

    private static final Map<String, Theme> THEMES = new LinkedHashMap<>();

    static {
        register(new Theme("clean",
                new Color(0xFA, 0xFA, 0xF7), new Color(0x1A, 0x1F, 0x36), new Color(0x2B, 0x2F, 0x3A),
                new Color(0x2F, 0x6F, 0xED), new Color(0x7A, 0x80, 0x8C), "Calibri", "Calibri"));
        register(new Theme("midnight",
                new Color(0x12, 0x16, 0x2B), new Color(0xFF, 0xFF, 0xFF), new Color(0xD9, 0xDE, 0xEC),
                new Color(0x4F, 0xD1, 0xC5), new Color(0x8A, 0x93, 0xB2), "Calibri", "Calibri"));
    }

    private Themes() {
    }

    private static void register(Theme t) {
        THEMES.put(t.id(), t);
    }

    public static Set<String> ids() {
        return THEMES.keySet();
    }

    public static Theme get(String id) {
        Theme t = THEMES.get(id);
        if (t == null) {
            throw new IllegalArgumentException("Unknown theme: " + id);
        }
        return t;
    }
}
