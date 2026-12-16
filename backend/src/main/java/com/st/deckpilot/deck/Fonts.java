package com.st.deckpilot.deck;

import java.util.List;

/** Fonts the editor offers. Common in PowerPoint; LibreOffice substitutes close matches in the preview. */
public final class Fonts {

    public static final List<String> ALLOWED = List.of(
            "Calibri", "Arial", "Georgia", "Times New Roman", "Verdana", "Trebuchet MS", "Tahoma", "Garamond",
            "Courier New", "Nirmala UI", "Mangal");

    private Fonts() {
    }
}
