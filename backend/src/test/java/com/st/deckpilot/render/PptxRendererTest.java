package com.st.deckpilot.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.st.deckpilot.deck.Deck;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

class PptxRendererTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final PptxRenderer renderer = new PptxRenderer();

    private Deck sample(String theme) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/sample-deck.json")) {
            Deck d = mapper.readValue(in, Deck.class);
            return new Deck(d.schemaVersion(), d.id(), d.version(),
                    new Deck.Meta(d.meta().title(), d.meta().language(), d.meta().tone(), theme, d.meta().audience()),
                    d.slides());
        }
    }

    @Test
    void rendersOneSlidePerDeckSlideAndKeepsText() throws Exception {
        byte[] bytes = renderer.render(sample("midnight"));
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
            assertThat(ppt.getSlides()).hasSize(6);
            StringBuilder all = new StringBuilder();
            for (XSLFSlide s : ppt.getSlides()) {
                s.getShapes().forEach(sh -> {
                    if (sh instanceof org.apache.poi.xslf.usermodel.XSLFTextShape ts) {
                        all.append(ts.getText()).append('\n');
                    }
                });
            }
            assertThat(all.toString()).contains("What is Kafka?", "Partition: unit of parallelism and ordering");
        }
    }

    @Test
    void writesSpeakerNotes() throws Exception {
        byte[] bytes = renderer.render(sample("clean"));
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
            var notes = ppt.getSlides().get(1).getNotes();
            assertThat(notes).isNotNull();
            StringBuilder sb = new StringBuilder();
            notes.getShapes().forEach(sh -> {
                if (sh instanceof org.apache.poi.xslf.usermodel.XSLFTextShape ts) {
                    sb.append(ts.getText());
                }
            });
            assertThat(sb.toString()).contains("classic queue");
        }
    }

    @Test
    void failsOnUnknownTheme() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> renderer.render(sample("neon")));
    }
}
