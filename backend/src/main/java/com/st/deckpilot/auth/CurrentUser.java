package com.st.deckpilot.auth;

import jakarta.servlet.http.HttpServletRequest;

/** The logged-in user of the current request (set by {@link AuthInterceptor}). */
public record CurrentUser(long id, String email, boolean admin) {

    static final String ATTRIBUTE = "deckpilot.user";

    /** null when auth is turned off (tests) and no token was sent. */
    public static CurrentUser of(HttpServletRequest request) {
        return (CurrentUser) request.getAttribute(ATTRIBUTE);
    }

    public static CurrentUser require(HttpServletRequest request) {
        CurrentUser u = of(request);
        if (u == null) {
            throw new AuthException(401, "unauthorized", "Please log in");
        }
        return u;
    }
}
