package com.st.deckpilot.render;

/** Thrown when an uploaded template is unreadable or unusable. Mapped to HTTP 400. */
public class TemplateException extends RuntimeException {
    public TemplateException(String message) {
        super(message);
    }
}
