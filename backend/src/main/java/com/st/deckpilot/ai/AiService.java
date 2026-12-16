package com.st.deckpilot.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.st.deckpilot.deck.DeckValidator;
import com.st.deckpilot.deck.Fonts;
import com.st.deckpilot.deck.RichText;
import com.st.deckpilot.render.Themes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Chat with the deck. The model answers with {"reply": "...", "deck": {...} | null}.
 * The proposed deck is cleaned up (ids, limits, unknown fields), validated with DeckValidator, and on errors the
 * model gets one more try with the error list. Providers are tried in order; the next one is used on quota/outage.
 */
@Service
public class AiService {

    /** partialSource: the document was too long, only selected parts were sent to the model. */
    public record Result(String reply, JsonNode deck, String provider, boolean partialSource) {
    }

    private static final Logger log = LoggerFactory.getLogger(AiService.class);
    private static final int MAX_ATTEMPTS = 2;
    private static final Set<String> LAYOUTS = Set.of("title", "bullets", "two_column", "image_left", "quote", "closing");
    private static final Set<String> TONES = Set.of("formal", "casual", "technical", "investor_pitch", "explainer");
    private static final Set<String> META_FIELDS = Set.of("title", "language", "tone", "themeId", "audience", "font");
    private static final Set<String> ALIGNS = Set.of("left", "center", "right");
    private static final String HEX = "^#[0-9A-Fa-f]{6}$";
    private static final String ID_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final List<LlmClient> providers;
    private final DeckValidator validator;
    private final ObjectMapper mapper;
    private final SourceStore sources;
    private final int sourceBudget;

    private final UsageService usage;

    public AiService(List<LlmClient> providers, DeckValidator validator, ObjectMapper mapper, SourceStore sources,
                     UsageService usage, @Value("${deckpilot.ai.source.prompt-chars:300000}") int sourceBudget) {
        this.usage = usage;
        this.providers = providers;
        this.validator = validator;
        this.mapper = mapper;
        this.sources = sources;
        this.sourceBudget = sourceBudget;
    }

    public List<String> enabledProviders() {
        return providers.stream().filter(LlmClient::configured).map(LlmClient::name).toList();
    }

    public Result chat(JsonNode currentDeck, List<LlmClient.Turn> history, boolean editingUpload,
                       SourceStore.Source source) {
        if (enabledProviders().isEmpty()) {
            throw new AiException("ai_not_configured",
                    "AI is not set up on the server. Add GEMINI_API_KEY (and optionally GROQ_API_KEY) to backend/.env",
                    false);
        }
        SourceStore.Selection selection = null;
        if (source != null) {
            String query = history.get(history.size() - 1).content() + " " + currentDeck.path("meta").path("title").asText("");
            selection = sources.select(source, query, sourceBudget);
        }
        Set<String> chunkIds = new HashSet<>();
        if (source != null) {
            source.chunks().forEach(c -> chunkIds.add(c.id()));
        }
        boolean partial = selection != null && selection.partial();
        String system = systemPrompt(currentDeck, editingUpload) + sourcePrompt(source, selection);
        List<LlmClient.Turn> turns = new ArrayList<>(history);

        for (int attempt = 1; ; attempt++) {
            String[] used = new String[1];
            String raw = callWithFallback(system, turns, used);

            List<String> problems = new ArrayList<>();
            ObjectNode answer = parse(raw, problems);
            if (answer != null) {
                String reply = answer.path("reply").asText("").trim();
                JsonNode proposed = answer.get("deck");
                if (proposed == null || proposed.isNull()) {
                    return new Result(reply.isEmpty() ? "Done." : reply, null, used[0], partial);
                }
                if (proposed.isObject()) {
                    ObjectNode deck = normalize((ObjectNode) proposed, currentDeck, source == null ? null : chunkIds);
                    problems.addAll(validator.validate(deck));
                    if (problems.isEmpty()) {
                        return new Result(reply.isEmpty() ? "Here is the updated deck." : reply, deck, used[0], partial);
                    }
                } else {
                    problems.add("\"deck\" must be an object or null");
                }
            }
            log.info("AI answer rejected (attempt {}): {}", attempt, problems);
            if (attempt >= MAX_ATTEMPTS) {
                throw new AiException("bad_answer",
                        "The AI could not produce a valid deck. Try asking in a simpler way.", false);
            }
            turns.add(new LlmClient.Turn("assistant", raw));
            turns.add(new LlmClient.Turn("user", "Your answer had these problems:\n- " + String.join("\n- ", problems)
                    + "\nReply again with the complete corrected JSON object only."));
        }
    }

    private String callWithFallback(String system, List<LlmClient.Turn> turns, String[] used) {
        AiException last = null;
        boolean hasImages = turns.stream().anyMatch(t -> !t.images().isEmpty());
        for (LlmClient p : providers) {
            if (!p.configured() || (hasImages && !p.supportsImages())) {
                continue;
            }
            try {
                String out = p.complete(system, turns);
                used[0] = p.name();
                usage.record(p.name(), false);
                return out;
            } catch (AiException e) {
                log.warn("{} failed: {}", p.name(), e.getMessage());
                if ("rate_limited".equals(e.code())) {
                    usage.record(p.name(), true); // the provider says its quota is used up
                }
                last = e;
                if (!e.fallback()) {
                    throw e;
                }
            }
        }
        if (last != null) {
            throw last;
        }
        throw hasImages
                ? new AiException("bad_request", "None of the AI providers set up on the server can read images", false)
                : new AiException("ai_not_configured", "No AI provider is configured", false);
    }

    // ---------------------------------------------------------------- parsing and clean-up

    private ObjectNode parse(String raw, List<String> problems) {
        String s = raw.trim();
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start < 0 || end <= start) {
            problems.add("The answer was not a JSON object");
            return null;
        }
        try {
            JsonNode n = mapper.readTree(s.substring(start, end + 1));
            if (n instanceof ObjectNode o) {
                return o;
            }
            problems.add("The answer was not a JSON object");
        } catch (JsonProcessingException e) {
            problems.add("The answer was not valid JSON: " + e.getOriginalMessage());
        }
        return null;
    }

    /**
     * Fixes what models commonly get wrong so a retry (and quota) is rarely needed: ids, version, unknown fields,
     * invalid enums, text over the limits. Slides that keep an existing id keep that slide's "source" link to the
     * uploaded file; the model cannot invent or move source links.
     */
    /** validChunks: ids of the attached source document, or null when none is attached (then existing ids are kept). */
    ObjectNode normalize(ObjectNode deck, JsonNode current, Set<String> validChunks) {
        ObjectNode out = mapper.createObjectNode();
        out.put("schemaVersion", 1);
        out.put("id", current.path("id").asText("d_" + randomId()));
        out.put("version", current.path("version").asInt(0) + 1);

        JsonNode curMeta = current.path("meta");
        JsonNode m = deck.path("meta").isObject() ? deck.path("meta") : curMeta;
        ObjectNode meta = out.putObject("meta");
        meta.put("title", cut(text(m, "title", curMeta.path("title").asText("Untitled deck")), 100));
        String lang = m.path("language").asText("");
        meta.put("language", lang.equals("en") || lang.equals("hi") ? lang : curMeta.path("language").asText("en"));
        String tone = m.path("tone").asText("");
        meta.put("tone", TONES.contains(tone) ? tone : curMeta.path("tone").asText("explainer"));
        String theme = m.path("themeId").asText("");
        meta.put("themeId", Themes.ids().contains(theme) ? theme : curMeta.path("themeId").asText("clean"));
        String audience = m.path("audience").asText("").trim();
        if (!audience.isEmpty()) {
            meta.put("audience", cut(audience, 100));
        }
        String font = (m.has("font") ? m : curMeta).path("font").asText("");
        if (Fonts.ALLOWED.contains(font)) {
            meta.put("font", font);
        }
        for (Iterator<String> it = meta.fieldNames(); it.hasNext(); ) {
            if (!META_FIELDS.contains(it.next())) {
                it.remove();
            }
        }

        Map<String, Integer> sourceLinks = new HashMap<>();
        Map<String, JsonNode> currentStyles = new HashMap<>();
        for (JsonNode s : current.path("slides")) {
            if (s.path("style").isObject()) {
                currentStyles.put(s.path("id").asText(), s.path("style"));
            }
            if (s.path("source").canConvertToInt() && s.path("source").asInt() > 0) {
                sourceLinks.put(s.path("id").asText(), s.path("source").asInt());
            }
        }

        ArrayNode slides = out.putArray("slides");
        Set<String> seen = new HashSet<>();
        for (JsonNode s : deck.path("slides")) {
            if (!s.isObject() || slides.size() >= 30) {
                continue;
            }
            ObjectNode slide = slides.addObject();
            String id = s.path("id").asText("");
            if (!id.matches("^s_[a-z0-9]{8}$") || !seen.add(id)) {
                do {
                    id = "s_" + randomId();
                } while (!seen.add(id));
            }
            slide.put("id", id);
            String layout = s.path("layout").asText("");
            slide.put("layout", LAYOUTS.contains(layout) ? layout : "bullets");
            slide.put("title", fit(text(s, "title", "Untitled slide"), 70, 120));
            ArrayNode bullets = slide.putArray("bullets");
            for (JsonNode b : s.path("bullets")) {
                String t = b.asText("").trim();
                if (!RichText.plain(t).isBlank() && bullets.size() < 5) {
                    bullets.add(fit(t, 140, 220));
                }
            }
            // Style: the model's version when it sent one, otherwise the slide's current style.
            ObjectNode style = sanitizeStyle(s.has("style") ? s.path("style") : currentStyles.get(id));
            if (style != null) {
                slide.set("style", style);
            }
            String notes = s.path("notes").asText("").trim();
            if (!notes.isEmpty()) {
                slide.put("notes", cut(notes, 600));
            }
            String keyword = s.path("image").path("keyword").asText("").trim();
            if (!keyword.isEmpty()) {
                slide.putObject("image").put("keyword", cut(keyword, 40));
            }
            Integer src = sourceLinks.get(id);
            if (src != null) {
                slide.put("source", src);
            }
            Set<String> refs = new java.util.LinkedHashSet<>();
            for (JsonNode c : s.path("sourceChunks")) {
                String ref = c.asText("").trim();
                if (ref.matches("^c\\d+$") && (validChunks == null || validChunks.contains(ref)) && refs.size() < 8) {
                    refs.add(ref);
                }
            }
            if (!refs.isEmpty()) {
                ArrayNode arr = slide.putArray("sourceChunks");
                refs.forEach(arr::add);
            }
        }
        return out;
    }

    /** Keeps markup when the visible text fits; otherwise shortens the plain text (formatting is dropped). */
    private static String fit(String t, int visible, int raw) {
        String plain = RichText.plain(t);
        if (plain.length() <= visible && t.length() <= raw) {
            return t;
        }
        return RichText.escape(cut(plain.trim(), visible));
    }

    /** Only known style fields with valid values; numbers are clamped to the schema ranges. null when empty. */
    private ObjectNode sanitizeStyle(JsonNode st) {
        if (st == null || !st.isObject()) {
            return null;
        }
        ObjectNode out = mapper.createObjectNode();
        for (String side : List.of("title", "body")) {
            String f = st.path(side + "Font").asText("");
            if (Fonts.ALLOWED.contains(f)) {
                out.put(side + "Font", f);
            }
            if (st.path(side + "Size").isNumber()) {
                double max = side.equals("title") ? 96 : 60;
                double min = side.equals("title") ? 12 : 10;
                out.put(side + "Size", Math.max(min, Math.min(max, st.path(side + "Size").asDouble())));
            }
            String c = st.path(side + "Color").asText("");
            if (c.matches(HEX)) {
                out.put(side + "Color", c);
            }
            String a = st.path(side + "Align").asText("");
            if (ALIGNS.contains(a)) {
                out.put(side + "Align", a);
            }
        }
        if (st.path("lineSpacing").isNumber()) {
            out.put("lineSpacing", Math.max(0.8, Math.min(3, st.path("lineSpacing").asDouble())));
        }
        String bg = st.path("background").asText("");
        if (bg.matches(HEX)) {
            out.put("background", bg);
        }
        return out.isEmpty() ? null : out;
    }

    private static String text(JsonNode n, String field, String fallback) {
        String t = n.path(field).asText("").trim();
        return t.isEmpty() ? fallback : t;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1).trim() + "…";
    }

    private static String randomId() {
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(ID_CHARS.charAt(RANDOM.nextInt(ID_CHARS.length())));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- prompt

    private String sourcePrompt(SourceStore.Source source, SourceStore.Selection sel) {
        if (source == null || sel == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("""

                SOURCE DOCUMENT: "%s"
                The user attached this document. When they ask for a deck or slides, build them from this document:
                - First understand the whole document: its main message, structure and key facts, numbers and names.
                - Pick the most important points; do not copy long sentences, turn them into short bullets.
                - Use only facts from the document. Do not invent numbers, names, dates or claims. If something the user \
                asks for is not in the document, say so in "reply".
                - For every slide built from the document, set "sourceChunks" to the ids of the passages you used, \
                e.g. ["c3","c7"].
                - Put helpful detail (context, numbers, explanations from the document) into the speaker notes.
                """.formatted(source.name()));
        if (sel.partial()) {
            sb.append("The document is long: below are the passages most relevant to the request plus passages spread "
                    + "across the whole document (").append(sel.chunks().size()).append(" of ")
                    .append(source.chunks().size()).append(").\n");
        }
        sb.append("PASSAGES:\n");
        for (SourceStore.Chunk c : sel.chunks()) {
            sb.append('[').append(c.id()).append("]\n").append(c.text()).append("\n\n");
        }
        return sb.toString();
    }

    private String systemPrompt(JsonNode deck, boolean editingUpload) {
        String deckJson;
        try {
            deckJson = mapper.writeValueAsString(deck);
        } catch (JsonProcessingException e) {
            deckJson = "{}";
        }
        return """
                You are DeckPilot, an assistant inside a presentation editor. You help the user create and edit \
                slide decks. Reply in the same language the user writes in (Hinglish is fine) for "reply"; write slide \
                text in the deck language (meta.language: "en" English, "hi" Hindi in Devanagari).

                Always answer with ONE JSON object and nothing else:
                {"reply": "<short message to the user, 1-3 sentences, plain text>", "deck": <full deck object or null>}

                - "deck": null when you only answer a question or need to ask something. Otherwise the COMPLETE \
                updated deck (all slides, not only the changed ones).
                - To create a new deck on a topic: replace all slides, set meta.title, usually 6-10 slides, start with \
                a "title" slide and end with a "closing" slide.
                - Keep the "id" of every existing slide you keep. For new slides use "id": "new".
                - Do not change slides the user did not ask about.
                - In "reply", say briefly what you changed. Do not paste the slides into "reply".

                Deck format:
                {"schemaVersion":1,"id":"...","version":0,
                 "meta":{"title":"max 100 chars","language":"en|hi",
                         "tone":"formal|casual|technical|investor_pitch|explainer","themeId":"%s","audience":"optional"},
                 "slides":[{"id":"s_xxxxxxxx","layout":"title|bullets|two_column|image_left|quote|closing",
                            "title":"max 70 chars","bullets":["max 5 items, each max 140 chars"],
                            "notes":"optional speaker notes, max 600 chars",
                            "image":{"keyword":"optional, only for image_left, max 40 chars"},
                            "sourceChunks":["optional ids of source passages used, e.g. c3"]}]}
                Layouts: title = opening slide, bullets become the subtitle. bullets = heading + up to 5 points. \
                two_column = bullets split into two columns. image_left = picture + bullets. quote = only the first \
                bullet, shown as a big quote. closing = last slide. Max 30 slides.
                The user may attach images (photos of notes or whiteboards, screenshots, charts, diagrams). Read them \
                carefully and use their content; copy numbers from charts exactly. If an image is unreadable, say so.
                Text formatting inside "title" and "bullets": **bold**, *italic*, __underline__, ~~strikethrough~~ \
                (they can be combined). Use bold sparingly for key words or numbers. Write \\* for a literal asterisk. \
                Limits (70 title / 140 bullet characters) count the visible text without the markers.
                Optional deck font: meta.font, one of %s.
                Optional per-slide "style" object (all fields optional, omit what you do not change; keep the existing \
                style of slides you do not touch): {"titleFont","titleSize" (12-96 pt),"titleColor" ("#RRGGBB"),\
                "titleAlign" ("left"|"center"|"right"),"bodyFont","bodySize" (10-60 pt),"bodyColor","bodyAlign",\
                "lineSpacing" (0.8-3, 1 = single),"background" ("#RRGGBB")}. Fonts must be from the list above. \
                Make sure text colors stay readable on the background.
                Good slides: short, concrete bullets (not full paragraphs), one idea per slide, details in notes.
                %s
                CURRENT DECK:
                %s
                """.formatted(String.join("|", Themes.ids()), String.join(", ", Fonts.ALLOWED),
                editingUpload ? "\nThe user is editing their own uploaded PowerPoint file. Its design, pictures and charts "
                        + "are kept automatically; you can only change text, order, add or remove slides. Keep existing "
                        + "slide ids so their original design is kept.\n" : "",
                deckJson);
    }
}
