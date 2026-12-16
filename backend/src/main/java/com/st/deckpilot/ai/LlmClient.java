package com.st.deckpilot.ai;

import java.util.List;

/** One chat model provider. Implementations must return the model's raw text (expected to be JSON). */
public interface LlmClient {

    /** An image attached to a user message. data is base64 (no "data:" prefix). */
    record Image(String mimeType, String data) {
    }

    /** One turn of the conversation. role is "user" or "assistant". */
    record Turn(String role, String content, List<Image> images) {
        public Turn {
            images = images == null ? List.of() : List.copyOf(images);
        }

        public Turn(String role, String content) {
            this(role, content, List.of());
        }
    }

    String name();

    /** False when no API key is set; such providers are skipped. */
    boolean configured();

    /** Whether the model can read images. Providers that cannot are skipped for messages with images. */
    default boolean supportsImages() {
        return false;
    }

    String complete(String system, List<Turn> turns);
}
