package com.st.deckpilot.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Holds uploaded source documents in memory, split into chunks (c1, c2, ...), for a few hours.
 * When a document is too big for one prompt, {@link #select} picks the chunks to send (retrieval):
 * BM25 keyword scoring against the user's request, topped up with evenly spaced chunks so the whole
 * document stays represented. Single-instance only; move to a database/vector store when scaling out.
 */
@Component
public class SourceStore {

    public record Chunk(String id, String text) {
    }

    public record Source(String id, String name, List<Chunk> chunks, int chars, Instant created) {
    }

    public record Selection(List<Chunk> chunks, boolean partial) {
    }

    private static final int CHUNK_CHARS = 1500;
    private static final int MAX_SOURCES = 200;
    private static final Duration TTL = Duration.ofHours(3);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final int maxChars;
    private final Map<String, Source> sources = new ConcurrentHashMap<>();

    public SourceStore(@Value("${deckpilot.ai.source.max-chars:1500000}") int maxChars) {
        this.maxChars = maxChars;
    }

    public Source add(String name, String rawText) {
        String text = rawText.replace("\r\n", "\n").replace('\r', '\n').replace('\u0000', ' ').strip();
        if (text.length() < 50) {
            throw new AiException("bad_source", "The content is too short. Give at least a few sentences.", false);
        }
        if (text.length() > maxChars) {
            throw new AiException("bad_source", "The content is too long (" + text.length() + " characters). The limit is "
                    + maxChars + ".", false);
        }
        evict();
        String id = "src_" + Long.toString(Math.abs(RANDOM.nextLong()), 36);
        Source s = new Source(id, name, chunk(text), text.length(), Instant.now());
        sources.put(id, s);
        return s;
    }

    public Optional<Source> get(String id) {
        Source s = id == null ? null : sources.get(id);
        if (s != null && s.created().plus(TTL).isBefore(Instant.now())) {
            sources.remove(id);
            return Optional.empty();
        }
        return Optional.ofNullable(s);
    }

    private void evict() {
        Instant cutoff = Instant.now().minus(TTL);
        sources.values().removeIf(s -> s.created().isBefore(cutoff));
        while (sources.size() >= MAX_SOURCES) {
            sources.values().stream().min(Comparator.comparing(Source::created))
                    .ifPresent(oldest -> sources.remove(oldest.id()));
        }
    }

    // ---------------------------------------------------------------- chunking

    /** Paragraph-aware chunks of about CHUNK_CHARS; very long paragraphs are cut at sentence ends. */
    static List<Chunk> chunk(String text) {
        List<String> pieces = new ArrayList<>();
        for (String para : text.split("\\n\\s*\\n")) {
            String p = para.strip().replaceAll("[ \\t]+", " ");
            if (p.isEmpty()) {
                continue;
            }
            while (p.length() > CHUNK_CHARS) {
                int cut = p.lastIndexOf(". ", CHUNK_CHARS);
                if (cut < CHUNK_CHARS / 2) {
                    cut = p.lastIndexOf(' ', CHUNK_CHARS);
                }
                if (cut < CHUNK_CHARS / 2) {
                    cut = CHUNK_CHARS - 1;
                }
                pieces.add(p.substring(0, cut + 1).strip());
                p = p.substring(cut + 1).strip();
            }
            if (!p.isEmpty()) {
                pieces.add(p);
            }
        }
        List<Chunk> chunks = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String piece : pieces) {
            if (!cur.isEmpty() && cur.length() + piece.length() + 2 > CHUNK_CHARS) {
                chunks.add(new Chunk("c" + (chunks.size() + 1), cur.toString()));
                cur.setLength(0);
            }
            if (!cur.isEmpty()) {
                cur.append("\n\n");
            }
            cur.append(piece);
        }
        if (!cur.isEmpty()) {
            chunks.add(new Chunk("c" + (chunks.size() + 1), cur.toString()));
        }
        return chunks;
    }

    // ---------------------------------------------------------------- retrieval

    /** Chunks to put in the prompt, in document order, within budgetChars. */
    public Selection select(Source s, String query, int budgetChars) {
        List<Chunk> all = s.chunks();
        if (s.chars() <= budgetChars) {
            return new Selection(all, false);
        }
        Set<Integer> picked = new HashSet<>();
        int used = 0;

        // Always keep the opening (title, abstract, intro).
        used += take(all, 0, picked);

        // Keyword relevance (BM25) for the request.
        double[] scores = bm25(all, tokens(query));
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            if (scores[i] > 0) {
                order.add(i);
            }
        }
        order.sort((a, b) -> Double.compare(scores[b], scores[a]));
        int relevantBudget = budgetChars * 2 / 3;
        for (int i : order) {
            if (used >= relevantBudget) {
                break;
            }
            if (!picked.contains(i) && used + all.get(i).text().length() <= budgetChars) {
                used += take(all, i, picked);
            }
        }

        // Fill the rest with evenly spaced chunks so every part of the document is represented.
        int remaining = all.size() - picked.size();
        if (remaining > 0) {
            double avg = (double) s.chars() / all.size();
            int room = (int) Math.max(1, (budgetChars - used) / avg);
            double step = Math.max(1.0, (double) all.size() / room);
            for (double x = 0; x < all.size(); x += step) {
                int i = (int) x;
                if (!picked.contains(i) && used + all.get(i).text().length() <= budgetChars) {
                    used += take(all, i, picked);
                }
            }
        }
        List<Chunk> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            if (picked.contains(i)) {
                out.add(all.get(i));
            }
        }
        return new Selection(out, true);
    }

    private static int take(List<Chunk> all, int i, Set<Integer> picked) {
        picked.add(i);
        return all.get(i).text().length();
    }

    private static double[] bm25(List<Chunk> chunks, List<String> query) {
        double k1 = 1.4;
        double b = 0.75;
        int n = chunks.size();
        List<Map<String, Integer>> tf = new ArrayList<>(n);
        Map<String, Integer> df = new HashMap<>();
        double totalLen = 0;
        for (Chunk c : chunks) {
            Map<String, Integer> counts = new HashMap<>();
            List<String> toks = tokens(c.text());
            totalLen += toks.size();
            for (String t : toks) {
                counts.merge(t, 1, Integer::sum);
            }
            for (String t : counts.keySet()) {
                df.merge(t, 1, Integer::sum);
            }
            tf.add(counts);
        }
        double avgLen = Math.max(1, totalLen / Math.max(1, n));
        double[] scores = new double[n];
        Set<String> q = new HashSet<>(query);
        for (int i = 0; i < n; i++) {
            Map<String, Integer> counts = tf.get(i);
            double len = counts.values().stream().mapToInt(Integer::intValue).sum();
            double s = 0;
            for (String t : q) {
                Integer f = counts.get(t);
                if (f == null) {
                    continue;
                }
                double idf = Math.log(1 + (n - df.get(t) + 0.5) / (df.get(t) + 0.5));
                s += idf * (f * (k1 + 1)) / (f + k1 * (1 - b + b * len / avgLen));
            }
            scores[i] = s;
        }
        return scores;
    }

    private static final Set<String> STOP = Set.of("the", "and", "for", "with", "this", "that", "from", "into", "are",
            "was", "were", "make", "create", "deck", "slide", "slides", "presentation", "ppt", "about", "please",
            "bana", "banao", "karo", "kar", "pe", "par", "ka", "ki", "ke", "se", "me", "mein", "aur", "hai", "ye", "is");

    private static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        for (String t : s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{M}\\p{N}]+")) {
            if (t.length() > 2 && !STOP.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }
}
