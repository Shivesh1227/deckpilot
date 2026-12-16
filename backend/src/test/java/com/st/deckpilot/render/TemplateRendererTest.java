package com.st.deckpilot.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.st.deckpilot.deck.Deck;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TemplateRendererTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final TemplateRenderer renderer = new TemplateRenderer();
    private Deck deck;
    private byte[] template;

    @BeforeEach
    void setUp() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/sample-deck.json")) {
            deck = mapper.readValue(in, Deck.class);
        }
        // Any valid .pptx works as a template; reuse our own renderer output (has POI's default master + layouts).
        template = new PptxRenderer().render(deck);
    }

    private String allText(XMLSlideShow ppt) {
        StringBuilder sb = new StringBuilder();
        for (XSLFSlide s : ppt.getSlides()) {
            for (XSLFShape sh : s.getShapes()) {
                if (sh instanceof XSLFTextShape ts) {
                    sb.append(ts.getText()).append('\n');
                }
            }
        }
        return sb.toString();
    }

    @Test
    void dropsTemplateSampleSlidesAndCreatesOnePerDeckSlide() throws Exception {
        byte[] out = renderer.render(deck, template);
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(out))) {
            assertThat(ppt.getSlides()).hasSize(deck.slides().size());
            String text = allText(ppt);
            assertThat(text).contains("What is Kafka?", "Partition: unit of parallelism and ordering", "Thank You");
        }
    }

    @Test
    void writesSpeakerNotes() throws Exception {
        byte[] out = renderer.render(deck, template);
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(out))) {
            var notes = ppt.getSlides().get(1).getNotes();
            assertThat(notes).isNotNull();
            StringBuilder sb = new StringBuilder();
            for (XSLFShape sh : notes.getShapes()) {
                if (sh instanceof XSLFTextShape ts) {
                    sb.append(ts.getText());
                }
            }
            assertThat(sb.toString()).contains("classic queue");
        }
    }

    @Test
    void inspectListsLayoutsAndMapsEveryDeckLayout() {
        Map<String, Object> info = renderer.inspect(template);
        assertThat((List<?>) info.get("layouts")).isNotEmpty();
        @SuppressWarnings("unchecked")
        Map<String, String> mapping = (Map<String, String>) info.get("mapping");
        assertThat(mapping).containsKeys("title", "bullets", "two_column", "image_left", "quote", "closing");
    }

    @Test
    void garbageBytesAreRejectedAsBadTemplate() {
        assertThrows(TemplateException.class, () -> renderer.render(deck, "not a pptx".getBytes()));
        assertThrows(TemplateException.class, () -> renderer.inspect("PK-but-not-really".getBytes()));
    }
}
