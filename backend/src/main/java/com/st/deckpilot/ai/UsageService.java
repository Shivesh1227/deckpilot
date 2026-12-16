package com.st.deckpilot.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

/**
 * Counts the requests sent to each AI provider per day. The providers do not tell us how much quota is left,
 * so "left" is an estimate: the configured daily limit minus our own count. If a provider answers "quota used up"
 * (HTTP 429), the day is marked as used up.
 * Google resets the Gemini free quota at midnight Pacific time, so the day is counted in that time zone.
 */
@Service
public class UsageService {

    public record Usage(String provider, int used, int limit, String resetsAt) {
        public int left() {
            return Math.max(0, limit - used);
        }
    }

    private static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");

    private final JdbcClient db;
    private final Map<String, Integer> limits;

    public UsageService(JdbcClient db,
                        @Value("${deckpilot.ai.gemini.daily-limit:500}") int gemini,
                        @Value("${deckpilot.ai.groq.daily-limit:1000}") int groq) {
        this.db = db;
        this.limits = Map.of("Gemini", gemini, "Groq", groq);
    }

    /** exhausted: the provider said the quota is used up, so show 0 left even if our count is lower. */
    public void record(String provider, boolean exhausted) {
        LocalDate day = today();
        int limit = limit(provider);
        if (exhausted) {
            set(day, provider, Math.max(used(day, provider), limit));
        } else {
            set(day, provider, used(day, provider) + 1);
        }
    }

    public Usage today(String provider) {
        ZonedDateTime next = ZonedDateTime.now(PACIFIC).toLocalDate().plusDays(1).atStartOfDay(PACIFIC);
        return new Usage(provider, used(today(), provider), limit(provider), next.toInstant().toString());
    }

    private int limit(String provider) {
        return limits.getOrDefault(provider, 0);
    }

    private static LocalDate today() {
        return LocalDate.now(PACIFIC);
    }

    private int used(LocalDate day, String provider) {
        return db.sql("SELECT calls FROM ai_usage WHERE usage_date = :d AND provider = :p")
                .param("d", day).param("p", provider).query(Integer.class).optional().orElse(0);
    }

    private void set(LocalDate day, String provider, int calls) {
        int n = db.sql("UPDATE ai_usage SET calls = :c WHERE usage_date = :d AND provider = :p")
                .param("c", calls).param("d", day).param("p", provider).update();
        if (n == 0) {
            try {
                db.sql("INSERT INTO ai_usage (usage_date, provider, calls) VALUES (:d, :p, :c)")
                        .param("d", day).param("p", provider).param("c", calls).update();
            } catch (DuplicateKeyException e) {
                db.sql("UPDATE ai_usage SET calls = :c WHERE usage_date = :d AND provider = :p")
                        .param("c", calls).param("d", day).param("p", provider).update();
            }
        }
    }
}
