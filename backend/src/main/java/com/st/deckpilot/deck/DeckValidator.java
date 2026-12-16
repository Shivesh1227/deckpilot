package com.st.deckpilot.deck;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import com.st.deckpilot.render.Themes;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Two layers of validation:
 * 1) JSON Schema (structure, limits)  2) semantic rules (unique ids, known theme).
 * Returns a list of human-readable errors; empty list == valid.
 * The same error list is later fed back to the LLM for auto-retry.
 */
@Component
public class DeckValidator {

    public static final int MAX_TITLE = 70;
    public static final int MAX_BULLET = 140;

    private final JsonSchema schema;

    public DeckValidator() {
        try (InputStream in = getClass().getResourceAsStream("/schema/deck.schema.json")) {
            if (in == null) {
                throw new IllegalStateException("deck.schema.json not found on classpath");
            }
            this.schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(in);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load deck schema", e);
        }
    }

    public List<String> validate(JsonNode deckJson) {
        List<String> errors = new ArrayList<>();
        for (ValidationMessage m : schema.validate(deckJson)) {
            errors.add(m.getMessage());
        }
        if (!errors.isEmpty()) {
            return errors; // structure is broken; semantic checks would be noise
        }
        errors.addAll(semanticErrors(deckJson));
        return errors;
    }

    private List<String> semanticErrors(JsonNode deck) {
        List<String> errors = new ArrayList<>();

        String themeId = deck.path("meta").path("themeId").asText();
        if (!Themes.ids().contains(themeId)) {
            errors.add("meta.themeId '" + themeId + "' is unknown. Allowed: " + Themes.ids());
        }

        Set<String> seen = new HashSet<>();
        int i = 0;
        for (JsonNode slide : deck.path("slides")) {
            i++;
            String id = slide.path("id").asText();
            if (!seen.add(id)) {
                errors.add("slides[" + (i - 1) + "].id '" + id + "' is duplicated");
            }
            // Visible length (without formatting markers).
            String title = RichText.plain(slide.path("title").asText());
            if (title.isBlank()) {
                errors.add("slides[" + (i - 1) + "].title is empty");
            } else if (title.length() > MAX_TITLE) {
                errors.add("slides[" + (i - 1) + "].title is longer than " + MAX_TITLE + " characters");
            }
            int j = 0;
            for (JsonNode b : slide.path("bullets")) {
                String t = RichText.plain(b.asText());
                if (t.isBlank()) {
                    errors.add("slides[" + (i - 1) + "].bullets[" + j + "] is empty");
                } else if (t.length() > MAX_BULLET) {
                    errors.add("slides[" + (i - 1) + "].bullets[" + j + "] is longer than " + MAX_BULLET + " characters");
                }
                j++;
            }
        }
        return errors;
    }
}
