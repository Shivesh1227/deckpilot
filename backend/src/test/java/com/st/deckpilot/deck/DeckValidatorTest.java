package com.st.deckpilot.deck;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DeckValidatorTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final DeckValidator validator = new DeckValidator();
    private ObjectNode deck;

    @BeforeEach
    void load() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/sample-deck.json")) {
            deck = (ObjectNode) mapper.readTree(in);
        }
    }

    @Test
    void sampleDeckIsValid() {
        assertThat(validator.validate(deck)).isEmpty();
    }

    @Test
    void rejectsMoreThanFiveBullets() {
        ArrayNode bullets = (ArrayNode) deck.path("slides").get(1).path("bullets");
        bullets.add("extra one");
        bullets.add("extra two");
        List<String> errors = validator.validate(deck);
        assertThat(errors).isNotEmpty();
    }

    @Test
    void rejectsTooLongTitle() {
        ((ObjectNode) deck.path("slides").get(1)).put("title", "x".repeat(71));
        assertThat(validator.validate(deck)).isNotEmpty();
    }

    @Test
    void rejectsUnknownLayout() {
        ((ObjectNode) deck.path("slides").get(1)).put("layout", "fancy");
        assertThat(validator.validate(deck)).isNotEmpty();
    }

    @Test
    void rejectsDuplicateSlideIds() {
        ((ObjectNode) deck.path("slides").get(2)).put("id", "s_aaaa0002");
        List<String> errors = validator.validate(deck);
        assertThat(errors).anyMatch(e -> e.contains("duplicated"));
    }

    @Test
    void rejectsUnknownTheme() {
        ((ObjectNode) deck.path("meta")).put("themeId", "neon");
        List<String> errors = validator.validate(deck);
        assertThat(errors).anyMatch(e -> e.contains("themeId"));
    }

    @Test
    void rejectsExtraProperties() {
        deck.put("surprise", true);
        assertThat(validator.validate(deck)).isNotEmpty();
    }
}
