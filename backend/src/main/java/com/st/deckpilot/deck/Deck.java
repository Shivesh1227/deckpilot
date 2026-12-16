package com.st.deckpilot.deck;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record Deck(int schemaVersion, String id, int version, Meta meta, List<Slide> slides) {

    /** font: optional deck-wide font (overrides the theme's fonts). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Meta(String title, String language, String tone, String themeId, String audience, String font) {
        public Meta(String title, String language, String tone, String themeId, String audience) {
            this(title, language, tone, themeId, audience, null);
        }
    }

    /**
     * title and bullets may contain inline markup (see {@link RichText}).
     * source: 1-based slide number in an imported .pptx; set only for slides opened with "Edit".
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Slide(String id, String layout, String title, List<String> bullets,
                        String notes, Image image, List<String> sourceChunks, Integer source, Style style) {
        public Slide(String id, String layout, String title, List<String> bullets, String notes, Image image,
                     List<String> sourceChunks, Integer source) {
            this(id, layout, title, bullets, notes, image, sourceChunks, source, null);
        }

        public List<String> bullets() {
            return bullets == null ? List.of() : bullets;
        }

        public Style style() {
            return style == null ? Style.NONE : style;
        }
    }

    /**
     * Per-slide text style; every field is optional and falls back to the theme (or the uploaded file's design).
     * Sizes in points, colors "#RRGGBB", align "left" | "center" | "right", lineSpacing a multiple (1.0 = single).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Style(String titleFont, Double titleSize, String titleColor, String titleAlign,
                        String bodyFont, Double bodySize, String bodyColor, String bodyAlign,
                        Double lineSpacing, String background) {
        public static final Style NONE = new Style(null, null, null, null, null, null, null, null, null, null);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Image(String keyword, String url, String credit) {
    }
}
