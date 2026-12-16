package com.st.deckpilot.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.st.deckpilot.ai.AiException;
import com.st.deckpilot.ai.AiService;
import com.st.deckpilot.ai.LlmClient;
import com.st.deckpilot.ai.RateLimiter;
import com.st.deckpilot.ai.SourceStore;
import com.st.deckpilot.ai.SourceText;
import com.st.deckpilot.ai.UsageService;
import com.st.deckpilot.auth.AuthService;
import com.st.deckpilot.auth.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    private static final int MAX_TURNS = 10;
    private static final int MAX_MESSAGE_CHARS = 20_000;
    private static final int MAX_IMAGES = 4;
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    private static final Set<String> IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/webp", "image/heic", "image/heif");

    private final AiService ai;
    private final RateLimiter limiter;
    private final SourceStore sources;

    private final AuthService auth;
    private final UsageService usage;

    public AiController(AiService ai, RateLimiter limiter, SourceStore sources, AuthService auth, UsageService usage) {
        this.usage = usage;
        this.ai = ai;
        this.limiter = limiter;
        this.sources = sources;
        this.auth = auth;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        List<String> p = ai.enabledProviders();
        return Map.of("enabled", !p.isEmpty(), "providers", p);
    }

    /**
     * What is left today. "you": the logged-in user's own AI messages (admins are unlimited).
     * "providers": the shared free-tier quota of each AI service, admins only (an estimate from our own counts).
     */
    @GetMapping("/usage")
    public Map<String, Object> usageInfo(HttpServletRequest request) {
        CurrentUser user = CurrentUser.of(request);
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> you = new LinkedHashMap<>();
        if (user != null && user.admin()) {
            you.put("unlimited", true);
        } else {
            RateLimiter.Status s = limiter.status(user == null ? "ip:" + request.getRemoteAddr() : "user:" + user.id());
            you.put("unlimited", false);
            you.put("dayLimit", s.dayLimit());
            you.put("dayUsed", s.dayUsed());
            you.put("dayLeft", s.dayLeft());
            you.put("minuteLeft", s.minuteLeft());
            you.put("resetsAt", s.dayResetsAt());
        }
        out.put("you", you);
        if (user != null && user.admin()) {
            List<Map<String, Object>> providers = new ArrayList<>();
            for (String name : ai.enabledProviders()) {
                UsageService.Usage u = usage.today(name);
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("name", name);
                p.put("used", u.used());
                p.put("limit", u.limit());
                p.put("left", u.left());
                p.put("resetsAt", u.resetsAt());
                providers.add(p);
            }
            out.put("providers", providers);
        }
        return out;
    }

    /**
     * Body: {"deck": {...current deck...}, "messages": [{"role": "user"|"assistant", "content": "..."}], "editingUpload": bool}
     * Answer: {"reply": "...", "deck": {...} | null, "provider": "Gemini"}
     */
    @PostMapping("/chat")
    public Map<String, Object> chat(@RequestBody JsonNode body, HttpServletRequest request) {
        JsonNode deck = body.path("deck");
        if (!deck.isObject()) {
            throw new AiException("bad_request", "deck is missing", false);
        }
        List<LlmClient.Turn> turns = new ArrayList<>();
        int imageCount = 0;
        for (JsonNode m : body.path("messages")) {
            String role = m.path("role").asText("");
            String content = m.path("content").asText("").trim();
            List<LlmClient.Image> images = role.equals("user") ? readImages(m.path("images")) : List.of();
            imageCount += images.size();
            if (imageCount > MAX_IMAGES) {
                throw new AiException("bad_request", "At most " + MAX_IMAGES + " images per message", false);
            }
            if (!(role.equals("user") || role.equals("assistant")) || (content.isEmpty() && images.isEmpty())) {
                continue;
            }
            if (content.length() > MAX_MESSAGE_CHARS) {
                throw new AiException("bad_request", "A message can be at most " + MAX_MESSAGE_CHARS + " characters", false);
            }
            if (content.isEmpty()) {
                content = "Use the attached image(s).";
            }
            turns.add(new LlmClient.Turn(role, content, images));
        }
        if (turns.isEmpty() || !turns.get(turns.size() - 1).role().equals("user")) {
            throw new AiException("bad_request", "The last message must be from the user", false);
        }
        if (turns.size() > MAX_TURNS) {
            turns = new ArrayList<>(turns.subList(turns.size() - MAX_TURNS, turns.size()));
        }
        while (!turns.get(0).role().equals("user")) {
            turns.remove(0); // providers expect the conversation to start with the user
        }

        SourceStore.Source source = null;
        String sourceId = body.path("sourceId").asText("");
        if (!sourceId.isEmpty()) {
            source = sources.get(sourceId).orElseThrow(() -> new AiException("source_expired",
                    "The attached document has expired on the server. Attach it again.", false));
        }

        CurrentUser user = CurrentUser.of(request);
        if (user == null) {
            limiter.acquire("ip:" + request.getRemoteAddr()); // only when auth is turned off
        } else if (!user.admin()) {
            limiter.acquire("user:" + user.id()); // admins have no limit
        }
        AiService.Result r = ai.chat(deck, turns, body.path("editingUpload").asBoolean(false), source);
        if (user != null) {
            auth.countAiMessage(user.id());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reply", r.reply());
        out.put("deck", r.deck());
        out.put("provider", r.provider());
        out.put("partialSource", r.partialSource());
        return out;
    }

    /** Attach a source document: multipart "file" (PDF, DOCX, TXT, MD) or form field "text" (pasted content). */
    @PostMapping("/sources")
    public Map<String, Object> addSource(@RequestParam(value = "file", required = false) MultipartFile file,
                                         @RequestParam(value = "text", required = false) String text,
                                         @RequestParam(value = "name", required = false) String name)
            throws IOException {
        SourceStore.Source s;
        if (file != null && !file.isEmpty()) {
            String filename = file.getOriginalFilename() == null ? "document" : file.getOriginalFilename();
            s = sources.add(filename, SourceText.extract(filename, file.getBytes()));
        } else if (text != null && !text.isBlank()) {
            s = sources.add(name == null || name.isBlank() ? "Pasted text" : name.strip(), text);
        } else {
            throw new AiException("bad_source", "Attach a file or paste some text", false);
        }
        String all = String.join(" ", s.chunks().stream().map(SourceStore.Chunk::text).toList());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", s.id());
        out.put("name", s.name());
        out.put("chars", s.chars());
        out.put("words", all.isBlank() ? 0 : all.trim().split("\\s+").length);
        out.put("chunks", s.chunks().size());
        return out;
    }

    /** Text of specific passages, so the editor can show what a slide was based on. ids: "c1,c4". */
    @GetMapping("/sources/{id}/chunks")
    public Map<String, Object> chunks(@PathVariable("id") String id, @RequestParam("ids") String ids) {
        SourceStore.Source s = sources.get(id).orElseThrow(() -> new AiException("source_expired",
                "The document is no longer available on the server.", false));
        Set<String> wanted = new HashSet<>(Arrays.asList(ids.split(",")));
        List<Map<String, String>> out = new ArrayList<>();
        for (SourceStore.Chunk c : s.chunks()) {
            if (wanted.contains(c.id()) && out.size() < 20) {
                out.add(Map.of("id", c.id(), "text", c.text()));
            }
        }
        return Map.of("chunks", out);
    }

    /** images: [{"mimeType": "image/jpeg", "data": "<base64>"}]. Checks type, base64 and size. */
    private List<LlmClient.Image> readImages(JsonNode node) {
        List<LlmClient.Image> out = new ArrayList<>();
        for (JsonNode im : node) {
            String type = im.path("mimeType").asText("").toLowerCase(java.util.Locale.ROOT);
            String data = im.path("data").asText("");
            if (!IMAGE_TYPES.contains(type)) {
                throw new AiException("bad_request", "Images must be PNG, JPEG, WEBP or HEIC", false);
            }
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(data);
            } catch (IllegalArgumentException e) {
                throw new AiException("bad_request", "An image could not be read", false);
            }
            if (bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
                throw new AiException("bad_request", "Each image can be at most 5 MB", false);
            }
            out.add(new LlmClient.Image(type, data));
        }
        return out;
    }

    @ExceptionHandler(AiException.class)
    public ResponseEntity<Map<String, Object>> aiError(AiException e) {
        HttpStatus status = switch (e.code()) {
            case "bad_request", "bad_source" -> HttpStatus.BAD_REQUEST;
            case "source_expired" -> HttpStatus.GONE;
            case "rate_limited" -> HttpStatus.TOO_MANY_REQUESTS;
            case "ai_not_configured" -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.BAD_GATEWAY;
        };
        return ResponseEntity.status(status).body(Map.of("error", e.code(), "details", List.of(e.getMessage())));
    }
}
