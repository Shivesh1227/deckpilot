package com.st.deckpilot.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Reads "Authorization: Bearer <token>" and puts the user on the request.
 * Every /api route needs a logged-in user except sign up / log in; /api/admin needs an admin.
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private final AuthService auth;
    private final boolean required;

    public AuthInterceptor(AuthService auth, @Value("${deckpilot.auth.required:true}") boolean required) {
        this.auth = auth;
        this.required = required;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (CorsUtils.isPreFlightRequest(request)) {
            return true;
        }
        String token = bearer(request);
        CurrentUser user = auth.resolve(token).orElse(null);
        if (user != null) {
            request.setAttribute(CurrentUser.ATTRIBUTE, user);
        }
        String path = request.getRequestURI();
        if (path.startsWith("/api/admin")) {
            if (user == null) {
                throw new AuthException(401, "unauthorized", "Please log in");
            }
            if (!user.admin()) {
                throw new AuthException(403, "forbidden", "Admins only");
            }
        }
        if (required && user == null) {
            throw new AuthException(401, "unauthorized",
                    token == null ? "Please log in" : "Your session has expired. Please log in again.");
        }
        return true;
    }

    static String bearer(HttpServletRequest request) {
        String h = request.getHeader("Authorization");
        return h != null && h.regionMatches(true, 0, "Bearer ", 0, 7) ? h.substring(7).trim() : null;
    }
}
