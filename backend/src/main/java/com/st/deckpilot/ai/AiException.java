package com.st.deckpilot.ai;

/**
 * code: machine-readable reason sent to the frontend.
 * fallback: true when trying the next provider could help (rate limit, outage, timeout).
 */
public class AiException extends RuntimeException {

    private final String code;
    private final boolean fallback;

    public AiException(String code, String message, boolean fallback) {
        super(message);
        this.code = code;
        this.fallback = fallback;
    }

    public String code() {
        return code;
    }

    public boolean fallback() {
        return fallback;
    }
}
