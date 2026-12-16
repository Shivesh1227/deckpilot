package com.st.deckpilot.auth;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The logged-in user's saved work, so a reload (or another device) restores it:
 * the deck JSON, the editor mode, and the uploaded .pptx file.
 */
@RestController
@RequestMapping("/api/me/workspace")
public class WorkspaceController {

    private static final int MAX_DECK_CHARS = 2_000_000;
    private static final Set<String> MODES = Set.of("template", "edit");
    private static final MediaType PPTX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.presentationml.presentation");

    private final JdbcClient db;
    private final ObjectMapper mapper;

    public WorkspaceController(JdbcClient db, ObjectMapper mapper) {
        this.db = db;
        this.mapper = mapper;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> get(HttpServletRequest request) throws JsonProcessingException {
        long uid = CurrentUser.require(request).id();
        var row = db.sql("""
                        SELECT deck_json, mode, template_name, (template_bytes IS NOT NULL) AS has_template, updated_at
                        FROM workspaces WHERE user_id = :u""")
                .param("u", uid).query().listOfRows().stream().findFirst();
        if (row.isEmpty()) {
            return ResponseEntity.noContent().build();
        }
        var r = row.get();
        Map<String, Object> out = new LinkedHashMap<>();
        Object json = r.get("deck_json");
        out.put("deck", json == null ? null : mapper.readTree(clob(json)));
        out.put("mode", r.get("mode"));
        out.put("templateName", r.get("template_name"));
        out.put("hasTemplate", Boolean.TRUE.equals(r.get("has_template")));
        out.put("updatedAt", String.valueOf(r.get("updated_at")));
        return ResponseEntity.ok(out);
    }

    /** Body: {"deck": {...}, "mode": "template" | "edit" | null}. The deck is saved as is (even half-edited). */
    @PutMapping
    public Map<String, Object> save(@RequestBody JsonNode body, HttpServletRequest request) throws JsonProcessingException {
        long uid = CurrentUser.require(request).id();
        JsonNode deck = body.path("deck");
        if (!deck.isObject() || !deck.path("slides").isArray()) {
            throw new AuthException(400, "bad_request", "deck must be a deck object");
        }
        String json = mapper.writeValueAsString(deck);
        if (json.length() > MAX_DECK_CHARS) {
            throw new AuthException(413, "too_large", "This deck is too large to save");
        }
        String mode = body.path("mode").asText("");
        upsert(uid);
        db.sql("UPDATE workspaces SET deck_json = :d, mode = :m, updated_at = :now WHERE user_id = :u")
                .param("d", json).param("m", MODES.contains(mode) ? mode : null)
                .param("now", now()).param("u", uid).update();
        return Map.of("ok", true);
    }

    /** Multipart field "template": the uploaded .pptx (same checks as the render endpoints). */
    @PutMapping("/template")
    public Map<String, Object> saveTemplate(@RequestParam("template") MultipartFile file, HttpServletRequest request)
            throws IOException {
        long uid = CurrentUser.require(request).id();
        byte[] bytes = file.getBytes();
        if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K') {
            throw new AuthException(400, "invalid_template", "File is not a valid .pptx");
        }
        String name = file.getOriginalFilename() == null ? "template.pptx" : file.getOriginalFilename();
        if (name.length() > 255) {
            name = name.substring(name.length() - 255);
        }
        upsert(uid);
        db.sql("UPDATE workspaces SET template_name = :n, template_bytes = :b, updated_at = :now WHERE user_id = :u")
                .param("n", name).param("b", bytes).param("now", now()).param("u", uid).update();
        return Map.of("ok", true);
    }

    @GetMapping("/template")
    public ResponseEntity<byte[]> template(HttpServletRequest request) {
        long uid = CurrentUser.require(request).id();
        var row = db.sql("SELECT template_name, template_bytes FROM workspaces WHERE user_id = :u AND template_bytes IS NOT NULL")
                .param("u", uid).query().listOfRows().stream().findFirst();
        if (row.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        HttpHeaders h = new HttpHeaders();
        h.setContentDisposition(ContentDisposition.attachment()
                .filename(String.valueOf(row.get().get("template_name")), StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(h).contentType(PPTX).body((byte[]) row.get().get("template_bytes"));
    }

    @DeleteMapping("/template")
    public Map<String, Object> deleteTemplate(HttpServletRequest request) {
        long uid = CurrentUser.require(request).id();
        db.sql("UPDATE workspaces SET template_name = NULL, template_bytes = NULL, mode = NULL, updated_at = :now "
                + "WHERE user_id = :u").param("now", now()).param("u", uid).update();
        return Map.of("ok", true);
    }

    private void upsert(long uid) {
        Integer n = db.sql("SELECT COUNT(*) FROM workspaces WHERE user_id = :u").param("u", uid)
                .query(Integer.class).single();
        if (n == 0) {
            try {
                db.sql("INSERT INTO workspaces (user_id, updated_at) VALUES (:u, :now)")
                        .param("u", uid).param("now", now()).update();
            } catch (org.springframework.dao.DuplicateKeyException ignored) {
                // created by a parallel request
            }
        }
    }

    /** H2 returns TEXT as a Clob, PostgreSQL as a String. */
    private static String clob(Object v) {
        if (v instanceof java.sql.Clob c) {
            try {
                return c.getSubString(1, (int) c.length());
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(e);
            }
        }
        return String.valueOf(v);
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }
}
