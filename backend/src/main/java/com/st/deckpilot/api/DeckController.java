package com.st.deckpilot.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.st.deckpilot.deck.Deck;
import com.st.deckpilot.deck.DeckValidator;
import com.st.deckpilot.render.PptxRenderer;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/decks")
public class DeckController {

    static final MediaType PPTX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.presentationml.presentation");

    private final ObjectMapper mapper;
    private final DeckValidator validator;
    private final PptxRenderer renderer;

    public DeckController(ObjectMapper mapper, DeckValidator validator, PptxRenderer renderer) {
        this.mapper = mapper;
        this.validator = validator;
        this.renderer = renderer;
    }

    @GetMapping("/sample")
    public JsonNode sample() throws IOException {
        try (InputStream in = new ClassPathResource("sample-deck.json").getInputStream()) {
            return mapper.readTree(in);
        }
    }

    @PostMapping("/validate")
    public ResponseEntity<?> validate(@RequestBody JsonNode body) {
        List<String> errors = validator.validate(body);
        if (!errors.isEmpty()) {
            throw new InvalidDeckException(errors);
        }
        return ResponseEntity.ok(java.util.Map.of("valid", true));
    }

    @PostMapping("/render")
    public ResponseEntity<byte[]> render(@RequestBody JsonNode body) throws IOException {
        List<String> errors = validator.validate(body);
        if (!errors.isEmpty()) {
            throw new InvalidDeckException(errors);
        }
        Deck deck = mapper.treeToValue(body, Deck.class);
        byte[] bytes = renderer.render(deck);

        String filename = deck.meta().title().replaceAll("[^\\p{L}\\p{N}._ -]", "").trim();
        if (filename.isEmpty()) {
            filename = "deck";
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(
                ContentDisposition.attachment().filename(filename + ".pptx", StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).contentType(PPTX).body(bytes);
    }
}
