package com.st.deckpilot.deck;

import java.util.ArrayList;
import java.util.List;

/**
 * Inline formatting inside titles and bullets, as small markers:
 * **bold**, *italic*, __underline__, ~~strike~~. A backslash makes the next character literal (\*).
 * A marker only counts when it has a matching closing marker later, so "5 * 3" stays plain text.
 * Mirrors frontend/lib/richtext.ts; keep both in sync.
 */
public final class RichText {

    public record Span(String text, boolean bold, boolean italic, boolean underline, boolean strike) {
    }

    private static final String[] MARKERS = {"**", "__", "~~", "*"};

    private RichText() {
    }

    public static List<Span> parse(String s) {
        List<Span> out = new ArrayList<>();
        if (s == null || s.isEmpty()) {
            return out;
        }
        boolean b = false, i = false, u = false, st = false;
        StringBuilder cur = new StringBuilder();
        int p = 0;
        while (p < s.length()) {
            char c = s.charAt(p);
            if (c == '\\' && p + 1 < s.length() && "*_~\\".indexOf(s.charAt(p + 1)) >= 0) {
                cur.append(s.charAt(p + 1));
                p += 2;
                continue;
            }
            String m = markerAt(s, p);
            if (m != null) {
                boolean open = switch (m) {
                    case "**" -> b;
                    case "__" -> u;
                    case "~~" -> st;
                    default -> i;
                };
                if (open || hasClosing(s, p + m.length(), m)) {
                    if (!cur.isEmpty()) {
                        out.add(new Span(cur.toString(), b, i, u, st));
                        cur.setLength(0);
                    }
                    switch (m) {
                        case "**" -> b = !b;
                        case "__" -> u = !u;
                        case "~~" -> st = !st;
                        default -> i = !i;
                    }
                    p += m.length();
                    continue;
                }
            }
            cur.append(c);
            p++;
        }
        if (!cur.isEmpty()) {
            out.add(new Span(cur.toString(), b, i, u, st));
        }
        return out;
    }

    /** The visible text, without markers. Limits are checked on this. */
    public static String plain(String s) {
        StringBuilder sb = new StringBuilder();
        for (Span sp : parse(s)) {
            sb.append(sp.text());
        }
        return sb.toString();
    }

    /** Makes literal text safe to put inside markup. */
    public static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            if ("*_~\\".indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** Builds markup from runs; neighbouring runs with the same formatting are merged. */
    public static String toMarkup(List<Span> spans) {
        List<Span> merged = new ArrayList<>();
        for (Span sp : spans) {
            if (sp.text().isEmpty()) {
                continue;
            }
            if (!merged.isEmpty()) {
                Span last = merged.get(merged.size() - 1);
                if (last.bold() == sp.bold() && last.italic() == sp.italic() && last.underline() == sp.underline()
                        && last.strike() == sp.strike()) {
                    merged.set(merged.size() - 1, new Span(last.text() + sp.text(), sp.bold(), sp.italic(),
                            sp.underline(), sp.strike()));
                    continue;
                }
            }
            merged.add(sp);
        }
        StringBuilder sb = new StringBuilder();
        for (Span sp : merged) {
            String open = (sp.bold() ? "**" : "") + (sp.italic() ? "*" : "") + (sp.underline() ? "__" : "")
                    + (sp.strike() ? "~~" : "");
            String close = new StringBuilder(open).reverse().toString();
            // Keep spaces outside the markers so "** word**" never happens.
            String t = sp.text();
            int a = 0;
            int z = t.length();
            while (a < z && t.charAt(a) == ' ') {
                a++;
            }
            while (z > a && t.charAt(z - 1) == ' ') {
                z--;
            }
            sb.append(t, 0, a);
            if (a < z) {
                sb.append(open).append(escape(t.substring(a, z))).append(close);
            }
            sb.append(t, z, t.length());
        }
        return sb.toString();
    }

    private static String markerAt(String s, int p) {
        for (String m : MARKERS) {
            if (s.startsWith(m, p)) {
                return m;
            }
        }
        return null;
    }

    private static boolean hasClosing(String s, int from, String m) {
        int p = from;
        while (p < s.length()) {
            if (s.charAt(p) == '\\') {
                p += 2;
                continue;
            }
            String at = markerAt(s, p);
            if (m.equals(at)) {
                return p > from; // "****" is not an empty bold span
            }
            p += at == null ? 1 : at.length();
        }
        return false;
    }
}
