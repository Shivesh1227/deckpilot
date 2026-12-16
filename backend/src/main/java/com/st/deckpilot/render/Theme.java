package com.st.deckpilot.render;

import java.awt.Color;

public record Theme(String id, Color background, Color title, Color text, Color accent,
                    Color muted, String headingFont, String bodyFont) {
}
