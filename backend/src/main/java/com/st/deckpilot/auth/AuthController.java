package com.st.deckpilot.auth;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;
import java.util.Map;

@RestController
public class AuthController {

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }



    /** Body: {"email": "...", "password": "..."}. Answer: {"token": "...", "user": {...}} */
    @PostMapping("/api/auth/signup")
    public Map<String, Object> signup(@RequestBody JsonNode body, HttpServletRequest request) {
        return answer(auth.signup(body.path("email").asText(""), body.path("password").asText(""),
                request.getRemoteAddr()));
    }

    @PostMapping("/api/auth/login")
    public Map<String, Object> login(@RequestBody JsonNode body, HttpServletRequest request) {
        return answer(auth.login(body.path("email").asText(""), body.path("password").asText(""),
                request.getRemoteAddr()));
    }

    @PostMapping("/api/auth/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        auth.logout(AuthInterceptor.bearer(request));
        return Map.of("ok", true);
    }

    @GetMapping("/api/auth/me")
    public Map<String, Object> me(HttpServletRequest request) {
        return Map.of("user", user(CurrentUser.require(request)));
    }

    // ---------------------------------------------------------------- admin

    @GetMapping("/api/admin/users")
    public Map<String, Object> users() {
        List<AuthService.UserRow> users = auth.users();
        return Map.of("users", users, "total", users.size());
    }

    /** Body: {"disabled": true|false} */
    @PostMapping("/api/admin/users/{id}/disabled")
    public Map<String, Object> setDisabled(@PathVariable("id") long id, @RequestBody JsonNode body) {
        auth.setDisabled(id, body.path("disabled").asBoolean(false));
        return Map.of("ok", true);
    }

    private static Map<String, Object> answer(AuthService.Session s) {
        return Map.of("token", s.token(), "user", user(s.user()));
    }

    private static Map<String, Object> user(CurrentUser u) {
        return Map.of("id", u.id(), "email", u.email(), "admin", u.admin());
    }

    /** Applies to every controller: interceptor errors (401/403) and account errors. */
    @RestControllerAdvice
    public static class Errors {
        @ExceptionHandler(AuthException.class)
        public ResponseEntity<Map<String, Object>> handle(AuthException e) {
            return ResponseEntity.status(e.status()).body(Map.of("error", e.code(), "details", List.of(e.getMessage())));
        }
    }
}
