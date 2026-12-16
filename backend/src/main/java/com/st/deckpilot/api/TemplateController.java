package com.st.deckpilot.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.st.deckpilot.deck.Deck;
import com.st.deckpilot.deck.DeckValidator;
import com.st.deckpilot.render.PptxImporter;
import com.st.deckpilot.render.PreviewService;
import com.st.deckpilot.render.TemplateException;
import com.st.deckpilot.render.TemplateRenderer;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Endpoints for "bring your own template" (.pptx). Multipart form-data. */
@RestController
public class TemplateController {

    private final ObjectMapper mapper;
    private final DeckValidator validator;
    private final TemplateRenderer renderer;
    private final PptxImporter importer;
    private final PreviewService preview;

    public TemplateController(ObjectMapper mapper, DeckValidator validator, TemplateRenderer renderer,
                              PptxImporter importer, PreviewService preview) {
        this.mapper = mapper;
        this.validator = validator;
        this.renderer = renderer;
        this.importer = importer;
        this.preview = preview;
    }

    /** Upload an existing .pptx, get back its text content as a Deck (plus warnings) to edit in the editor. */
    @PostMapping("/api/templates/import")
    public Map<String, Object> importDeck(@RequestParam("template") MultipartFile template) throws IOException {
        PptxImporter.Result result = importer.importDeck(readTemplate(template), template.getOriginalFilename());
        List<String> errors = validator.validate(mapper.valueToTree(result.deck()));
        if (!errors.isEmpty()) {
            throw new InvalidDeckException(errors);
        }
        return Map.of("deck", result.deck(), "warnings", result.warnings());
    }

    /** Upload a template, get back its layouts/placeholders and how our deck layouts will map onto it. */
    @PostMapping("/api/templates/inspect")
    public Map<String, Object> inspect(@RequestParam("template") MultipartFile template) throws IOException {
        return renderer.inspect(readTemplate(template));
    }

    /** Render a deck into the uploaded template. Fields: deck (JSON text), template (.pptx file). */
    @PostMapping("/api/decks/render-with-template")
    public ResponseEntity<byte[]> renderWithTemplate(@RequestParam("deck") String deckJson,
                                                     @RequestParam("template") MultipartFile template,
                                                     @RequestParam(value = "edit", defaultValue = "false") boolean edit)
            throws IOException {
        Deck deck = parseDeck(deckJson);
        byte[] bytes = build(deck, template, edit);

        String filename = deck.meta().title().replaceAll("[^\\p{L}\\p{N}._ -]", "").trim();
        if (filename.isEmpty()) {
            filename = "deck";
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(
                ContentDisposition.attachment().filename(filename + ".pptx", StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).contentType(DeckController.PPTX).body(bytes);
    }

    /** Render the deck into the template and return PNG images of each slide (real design preview). */
    @PostMapping("/api/decks/preview-with-template")
    public Map<String, Object> previewWithTemplate(@RequestParam("deck") String deckJson,
                                                   @RequestParam("template") MultipartFile template,
                                                   @RequestParam(value = "edit", defaultValue = "false") boolean edit)
            throws IOException {
        Deck deck = parseDeck(deckJson);
        return Map.of("slides", preview.slideImages(build(deck, template, edit)));
    }

    private Deck parseDeck(String deckJson) throws IOException {
        JsonNode node = mapper.readTree(deckJson);
        List<String> errors = validator.validate(node);
        if (!errors.isEmpty()) {
            throw new InvalidDeckException(errors);
        }
        return mapper.treeToValue(node, Deck.class);
    }

    /** edit=true keeps the uploaded file's own slides and only changes text; otherwise it is used as a template. */
    private byte[] build(Deck deck, MultipartFile template, boolean edit) throws IOException {
        byte[] file = readTemplate(template);
        return edit ? renderer.renderInPlace(deck, file) : renderer.render(deck, file);
    }

    private byte[] readTemplate(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new TemplateException("Template file is empty");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        if (name.endsWith(".potx") || name.endsWith(".ppt") || name.endsWith(".pot")) {
            throw new TemplateException("Only .pptx is supported. In PowerPoint use Save As > PowerPoint Presentation (.pptx)");
        }
        byte[] bytes = file.getBytes();
        // .pptx is a zip container -> must start with "PK"
        if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K') {
            throw new TemplateException("File is not a valid .pptx (not a zip container)");
        }
        return bytes;
    }
}
