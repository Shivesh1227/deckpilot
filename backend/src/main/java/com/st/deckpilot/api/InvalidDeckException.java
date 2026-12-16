package com.st.deckpilot.api;

import java.util.List;

public class InvalidDeckException extends RuntimeException {

    private final List<String> errors;

    public InvalidDeckException(List<String> errors) {
        super("Deck is invalid");
        this.errors = errors;
    }

    public List<String> getErrors() {
        return errors;
    }
}
