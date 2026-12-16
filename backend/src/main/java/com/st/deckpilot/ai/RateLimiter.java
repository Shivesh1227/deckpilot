package com.st.deckpilot.ai;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-client fixed-window limits (per minute and per day), in memory.
 * Protects the shared free API quota from one user. Single-instance only; use Redis when running several instances.
 */
@Component
public class RateLimiter {

    private record Window(long minute, int minuteCount, long day, int dayCount) {
    }

    private final int perMinute;
    private final int perDay;
    private final Clock clock;
    private final String label;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    @Autowired
    public RateLimiter(@Value("${deckpilot.ai.limit.per-minute:6}") int perMinute,
                       @Value("${deckpilot.ai.limit.per-day:100}") int perDay) {
        this(perMinute, perDay, "AI messages", Clock.systemUTC());
    }

    /** label: what is being counted, used in the error message (e.g. "login attempts"). */
    public RateLimiter(int perMinute, int perDay, String label, Clock clock) {
        this.perMinute = perMinute;
        this.perDay = perDay;
        this.label = label;
        this.clock = clock;
    }

    /** What is left for a client right now, without counting a request. */
    public Status status(String clientKey) {
        long now = clock.millis();
        Window w = windows.get(clientKey);
        int mc = w != null && w.minute() == now / 60_000 ? w.minuteCount() : 0;
        int dc = w != null && w.day() == now / 86_400_000 ? w.dayCount() : 0;
        long nextDay = (now / 86_400_000 + 1) * 86_400_000;
        return new Status(perDay, dc, perMinute, mc, java.time.Instant.ofEpochMilli(nextDay).toString());
    }

    /** dayResetsAt: start of the next UTC day, when the daily count starts over. */
    public record Status(int dayLimit, int dayUsed, int minuteLimit, int minuteUsed, String dayResetsAt) {
        public int dayLeft() {
            return Math.max(0, dayLimit - dayUsed);
        }

        public int minuteLeft() {
            return Math.max(0, minuteLimit - minuteUsed);
        }
    }

    /** Counts one request for the client, or throws when a limit is reached. */
    public void acquire(String clientKey) {
        long now = clock.millis();
        long minute = now / 60_000;
        long day = now / 86_400_000;
        String[] error = new String[1];
        windows.compute(clientKey, (k, w) -> {
            int mc = w != null && w.minute() == minute ? w.minuteCount() : 0;
            int dc = w != null && w.day() == day ? w.dayCount() : 0;
            if (dc >= perDay) {
                error[0] = "You reached today's limit of " + perDay + " " + label + ". Try again tomorrow.";
                return w;
            }
            if (mc >= perMinute) {
                error[0] = "Too many " + label + " in a minute. Wait a moment and try again.";
                return w;
            }
            return new Window(minute, mc + 1, day, dc + 1);
        });
        if (error[0] != null) {
            throw new AiException("rate_limited", error[0], false);
        }
        if (windows.size() > 50_000) {
            windows.entrySet().removeIf(e -> e.getValue().day() != day);
        }
    }
}
