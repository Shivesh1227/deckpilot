package com.st.deckpilot.render;

import com.st.deckpilot.deck.Deck;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.sl.usermodel.TextShape;
import org.apache.poi.xslf.usermodel.SlideLayout;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSheet;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFSlideLayout;
import org.apache.poi.xslf.usermodel.XSLFSlideMaster;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextRun;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.springframework.stereotype.Component;

import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Renders a Deck into a user-supplied .pptx template.
 * The template's own masters/layouts/fonts/colors are kept; we only fill placeholders.
 * Our deck layouts (title, bullets, two_column, ...) are mapped to the template's standard layouts.
 */
@Component
public class TemplateRenderer {

    private static final Map<String, SlideLayout[]> PREFS = Map.of(
            "title", new SlideLayout[]{SlideLayout.TITLE},
            "closing", new SlideLayout[]{SlideLayout.TITLE, SlideLayout.SECTION_HEADER},
            "bullets", new SlideLayout[]{SlideLayout.TITLE_AND_CONTENT},
            "two_column", new SlideLayout[]{SlideLayout.TWO_OBJ, SlideLayout.TITLE_AND_CONTENT},
            "image_left", new SlideLayout[]{SlideLayout.TITLE_AND_CONTENT},
            "quote", new SlideLayout[]{SlideLayout.TITLE_AND_CONTENT, SlideLayout.TITLE_ONLY});

    private record Match(XSLFSlideLayout layout, boolean exact) {
    }

    // ---------------------------------------------------------------- render

    public byte[] render(Deck deck, byte[] templateBytes) throws IOException {
        try (XMLSlideShow ppt = open(templateBytes); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            List<XSLFSlideLayout> all = allLayouts(ppt);
            if (all.isEmpty()) {
                throw new TemplateException("Template has no slide layouts");
            }
            int existing = ppt.getSlides().size();
            for (int i = 0; i < existing; i++) {
                ppt.removeSlide(0); // drop the template's sample slides, keep masters/layouts
            }
            Dimension size = ppt.getPageSize();
            Map<String, Match> chosen = new HashMap<>();
            for (Deck.Slide slide : deck.slides()) {
                Match m = chosen.computeIfAbsent(slide.layout(), k -> pick(ppt, all, k));
                fill(ppt, m.layout(), slide, size, deck.meta().font());
            }
            ppt.write(out);
            return out.toByteArray();
        }
    }

    /**
     * "Edit existing" mode: keeps the original slides (design, images, charts) of the uploaded file and only writes
     * back the text that changed. Slides with a {@code source} map to the original slide with that number;
     * slides without one are new and are built from the file's layouts. Original slides not in the deck are removed.
     */
    public byte[] renderInPlace(Deck deck, byte[] originalBytes) throws IOException {
        try (XMLSlideShow ppt = open(originalBytes); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            List<XSLFSlide> originals = new ArrayList<>(ppt.getSlides());
            List<XSLFSlideLayout> all = allLayouts(ppt);
            Dimension size = ppt.getPageSize();
            Map<String, Match> chosen = new HashMap<>();
            Set<Integer> used = new HashSet<>();
            List<XSLFSlide> order = new ArrayList<>();

            for (Deck.Slide d : deck.slides()) {
                Integer src = d.source();
                if (src != null && src >= 1 && src <= originals.size() && used.add(src)) {
                    XSLFSlide s = originals.get(src - 1);
                    applyEdits(ppt, s, d, src, size, deck.meta().font());
                    order.add(s);
                } else {
                    if (all.isEmpty()) {
                        throw new TemplateException("Template has no slide layouts");
                    }
                    Match m = chosen.computeIfAbsent(d.layout(), k -> pick(ppt, all, k));
                    order.add(fill(ppt, m.layout(), d, size, deck.meta().font()));
                }
            }
            for (int i = originals.size() - 1; i >= 0; i--) {
                if (!used.contains(i + 1)) {
                    ppt.removeSlide(ppt.getSlides().indexOf(originals.get(i)));
                }
            }
            for (int i = 0; i < order.size(); i++) {
                ppt.setSlideOrder(order.get(i), i);
            }
            ppt.write(out);
            return out.toByteArray();
        }
    }

    private void applyEdits(XMLSlideShow ppt, XSLFSlide s, Deck.Slide d, int slideNumber, Dimension size,
                            String deckFont) {
        SlideText.Extracted ex = SlideText.extract(s);
        SlideText.View v = SlideText.view(ex, s, slideNumber);

        // title
        if (!d.title().equals(v.title())) {
            if (ex.title().isEmpty()) {
                addTextBox(s, List.of(d.title()), 40, 24, size.getWidth() - 80, 60, 30, true);
            } else {
                SlideText.setText(ex.title().get(0).xml(), d.title());
                for (int i = 1; i < ex.title().size(); i++) {
                    SlideText.remove(ex.title().get(i).xml());
                }
            }
        }

        // bullets: compare by position with what the editor was shown; lines past the editable 5 stay untouched
        List<String> nb = d.bullets();
        List<String> shown = v.bullets();
        if (!nb.equals(shown)) {
            List<SlideText.Para> lines = ex.lines();
            List<org.openxmlformats.schemas.drawingml.x2006.main.CTTextParagraph> toRemove = new ArrayList<>();
            for (int i = 0; i < shown.size(); i++) {
                if (i < nb.size()) {
                    if (!nb.get(i).equals(shown.get(i))) {
                        SlideText.setText(lines.get(i).xml(), nb.get(i));
                    }
                } else {
                    toRemove.add(lines.get(i).xml());
                }
            }
            if (nb.size() > shown.size()) {
                List<String> extra = nb.subList(shown.size(), nb.size());
                var anchor = shown.isEmpty() ? emptyBodyParagraph(s) : lines.get(shown.size() - 1).xml();
                if (anchor == null) {
                    addTextBox(s, extra, 40, 110, size.getWidth() - 80, size.getHeight() - 160, 22, false);
                } else {
                    int start = 0;
                    if (shown.isEmpty()) {
                        SlideText.setText(anchor, extra.get(0)); // reuse the empty placeholder paragraph
                        start = 1;
                    }
                    for (int i = start; i < extra.size(); i++) {
                        anchor = SlideText.insertAfter(anchor, extra.get(i));
                    }
                }
            }
            toRemove.forEach(SlideText::remove);
        }

        // notes
        String newNotes = d.notes() == null ? "" : d.notes();
        String oldNotes = v.notes() == null ? "" : v.notes();
        if (!newNotes.equals(oldNotes)) {
            XSLFTextShape body = SlideText.notesBody(ppt.getNotesSlide(s));
            if (body != null) {
                body.setText(newNotes);
            }
        }
        applyStyle(s, d.style(), deckFont);
    }

    /**
     * Applies only what the user set (slide style, deck font) on top of the file's own design.
     * Body style covers the editable lines (the first five), like the editor shows them.
     */
    private void applyStyle(XSLFSlide s, Deck.Style st, String deckFont) {
        String titleFont = st.titleFont() != null ? st.titleFont() : deckFont;
        String bodyFont = st.bodyFont() != null ? st.bodyFont() : deckFont;
        java.awt.Color bg = PptxRenderer.color(st.background());
        if (bg != null) {
            s.getBackground().setFillColor(bg);
        }
        boolean titleSet = titleFont != null || st.titleSize() != null || st.titleColor() != null || st.titleAlign() != null;
        boolean bodySet = bodyFont != null || st.bodySize() != null || st.bodyColor() != null || st.bodyAlign() != null
                || st.lineSpacing() != null;
        if (!titleSet && !bodySet) {
            return;
        }
        SlideText.Extracted ex = SlideText.extract(s); // fresh read: earlier edits changed the XML
        if (titleSet) {
            for (SlideText.Para p : ex.title()) {
                SlideText.style(p.xml(), titleFont, st.titleSize(), PptxRenderer.color(st.titleColor()),
                        PptxRenderer.align(st.titleAlign()), null, false);
            }
        }
        if (bodySet) {
            for (int i = 0; i < Math.min(SlideText.MAX_BULLETS, ex.lines().size()); i++) {
                SlideText.style(ex.lines().get(i).xml(), bodyFont, st.bodySize(), PptxRenderer.color(st.bodyColor()),
                        PptxRenderer.align(st.bodyAlign()), st.lineSpacing(), false);
            }
        }
    }

    /** First paragraph of an empty body/content placeholder on the slide, to put new bullets into. */
    private org.openxmlformats.schemas.drawingml.x2006.main.CTTextParagraph emptyBodyParagraph(XSLFSlide s) {
        for (XSLFTextShape ph : placeholders(s)) {
            Placeholder t = ph.getTextType();
            var paras = SlideText.xmlParagraphs(ph);
            if (!isTitle(t) && isBodyLike(t) && SlideText.paragraphs(ph).isEmpty() && !paras.isEmpty()) {
                return paras.get(0);
            }
        }
        return null;
    }

    private XSLFSlide fill(XMLSlideShow ppt, XSLFSlideLayout layout, Deck.Slide slide, Dimension size,
                           String deckFont) {
        XSLFSlide s = ppt.createSlide(layout);

        List<XSLFTextShape> titles = new ArrayList<>();
        List<XSLFTextShape> bodies = new ArrayList<>();
        for (XSLFTextShape ph : placeholders(s)) {
            Placeholder t = ph.getTextType();
            if (isTitle(t)) {
                titles.add(ph);
            } else if (isBodyLike(t)) {
                bodies.add(ph);
            }
        }
        bodies.sort(Comparator.<XSLFTextShape>comparingDouble(TemplateRenderer::x)
                .thenComparingDouble(TemplateRenderer::y));

        if (titles.isEmpty()) {
            addTextBox(s, List.of(slide.title()), 40, 24, size.getWidth() - 80, 60, 30, true);
        } else {
            setParagraphs(titles.get(0), List.of(slide.title()));
        }

        List<List<String>> groups = groupsFor(slide, bodies.size());
        if (bodies.isEmpty()) {
            if (!slide.bullets().isEmpty()) {
                addTextBox(s, slide.bullets(), 40, 110, size.getWidth() - 80, size.getHeight() - 160, 22, false);
            }
        } else {
            for (int i = 0; i < bodies.size(); i++) {
                XSLFTextShape b = bodies.get(i);
                List<String> g = i < groups.size() ? groups.get(i) : List.of();
                if (g.isEmpty()) {
                    s.removeShape(b); // unused placeholder would show "Click to add text"
                } else {
                    setParagraphs(b, g);
                    b.setTextAutofit(TextShape.TextAutofit.NORMAL);
                }
            }
        }
        writeNotes(ppt, s, slide.notes());
        applyStyle(s, slide.style(), deckFont);
        return s;
    }

    private List<List<String>> groupsFor(Deck.Slide slide, int bodyCount) {
        List<String> b = slide.bullets();
        if (b.isEmpty()) {
            return List.of();
        }
        switch (slide.layout()) {
            case "quote":
                return List.of(List.of("“" + b.get(0) + "”"));
            case "two_column":
                if (bodyCount >= 2) {
                    int mid = (b.size() + 1) / 2;
                    return List.of(b.subList(0, mid), b.subList(mid, b.size()));
                }
                return List.of(b);
            default:
                return List.of(b);
        }
    }

    // ---------------------------------------------------------------- inspect

    /** Describes a template: its layouts, their placeholders, and which layout each deck layout will use. */
    public Map<String, Object> inspect(byte[] templateBytes) {
        try (XMLSlideShow ppt = open(templateBytes)) {
            List<XSLFSlideLayout> all = allLayouts(ppt);
            Map<String, Object> res = new LinkedHashMap<>();
            Dimension size = ppt.getPageSize();
            res.put("slideSizePt", Map.of("width", (int) size.getWidth(), "height", (int) size.getHeight()));
            res.put("existingSlides", ppt.getSlides().size());

            List<Map<String, Object>> layouts = new ArrayList<>();
            int masterIndex = 0;
            for (XSLFSlideMaster m : ppt.getSlideMasters()) {
                for (XSLFSlideLayout l : m.getSlideLayouts()) {
                    Map<String, Object> info = new LinkedHashMap<>();
                    info.put("master", masterIndex);
                    info.put("name", layoutName(l));
                    info.put("type", String.valueOf(l.getType()));
                    List<String> phs = new ArrayList<>();
                    for (XSLFTextShape ph : placeholders(l)) {
                        phs.add(String.valueOf(ph.getTextType()));
                    }
                    info.put("placeholders", phs);
                    layouts.add(info);
                }
                masterIndex++;
            }
            res.put("layouts", layouts);

            Map<String, String> mapping = new LinkedHashMap<>();
            if (!all.isEmpty()) {
                for (String k : List.of("title", "bullets", "two_column", "image_left", "quote", "closing")) {
                    Match m = pick(ppt, all, k);
                    mapping.put(k, layoutName(m.layout()) + (m.exact() ? "" : " (fallback)"));
                }
            }
            res.put("mapping", mapping);
            return res;
        } catch (IOException e) {
            throw new TemplateException("Could not read template: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- layout picking

    private Match pick(XMLSlideShow ppt, List<XSLFSlideLayout> all, String deckLayout) {
        SlideLayout[] prefs = PREFS.getOrDefault(deckLayout, PREFS.get("bullets"));
        for (SlideLayout p : prefs) {
            for (XSLFSlideMaster m : ppt.getSlideMasters()) {
                XSLFSlideLayout l = m.getLayout(p);
                if (l != null) {
                    return new Match(l, p == prefs[0]);
                }
            }
        }
        // Many real templates mark their layouts as "custom", so the type lookup above finds nothing.
        // Score each layout by its placeholders and name instead.
        XSLFSlideLayout best = null;
        int bestScore = 0;
        for (XSLFSlideLayout l : all) {
            int sc = score(l, deckLayout);
            if (sc > bestScore) {
                best = l;
                bestScore = sc;
            }
        }
        if (best != null) {
            return new Match(best, bestScore >= 8);
        }
        for (XSLFSlideLayout l : all) {
            if (hasTitle(l) && hasBody(l)) {
                return new Match(l, false);
            }
        }
        for (XSLFSlideLayout l : all) {
            if (hasTitle(l)) {
                return new Match(l, false);
            }
        }
        return new Match(all.get(0), false);
    }

    private int score(XSLFSlideLayout l, String deckLayout) {
        boolean centered = false;
        boolean title = false;
        boolean subtitle = false;
        boolean content = false;
        boolean picture = false;
        int bodies = 0;
        for (XSLFTextShape ph : placeholders(l)) {
            Placeholder t = ph.getTextType();
            if (t == Placeholder.CENTERED_TITLE) {
                centered = true;
                title = true;
            } else if (t == Placeholder.TITLE) {
                title = true;
            } else if (t == Placeholder.SUBTITLE) {
                subtitle = true;
            } else if (t == Placeholder.PICTURE) {
                picture = true;
            } else if (t == null || t == Placeholder.BODY || t == Placeholder.CONTENT) {
                bodies++;
                content |= t == Placeholder.CONTENT;
            }
        }
        if (!title) {
            return 0;
        }
        String name = layoutName(l).toLowerCase();
        int sc;
        switch (deckLayout) {
            case "title", "closing" -> {
                sc = (centered ? 10 : 0) + (subtitle ? 3 : 0) + (name.contains("title slide") ? 5 : 0);
            }
            case "two_column" -> {
                sc = (bodies >= 2 ? 8 : bodies == 1 ? 3 : 0)
                        + (name.contains("two") || name.contains("comparison") ? 5 : 0);
                sc -= (centered ? 10 : 0) + (picture ? 5 : 0);
            }
            default -> {
                sc = (bodies == 1 ? 8 : bodies >= 2 ? 4 : 0) + (content ? 2 : 0)
                        + (name.contains("content") || name.contains("list") ? 3 : 0);
                sc -= (centered ? 10 : 0) + (picture ? 5 : 0);
            }
        }
        return Math.max(sc, 0);
    }

    private List<XSLFSlideLayout> allLayouts(XMLSlideShow ppt) {
        List<XSLFSlideLayout> all = new ArrayList<>();
        for (XSLFSlideMaster m : ppt.getSlideMasters()) {
            for (XSLFSlideLayout l : m.getSlideLayouts()) {
                all.add(l);
            }
        }
        return all;
    }

    private boolean hasTitle(XSLFSheet sheet) {
        for (XSLFTextShape ph : placeholders(sheet)) {
            if (isTitle(ph.getTextType())) {
                return true;
            }
        }
        return false;
    }

    private boolean hasBody(XSLFSheet sheet) {
        for (XSLFTextShape ph : placeholders(sheet)) {
            if (isBodyLike(ph.getTextType())) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- helpers

    private XMLSlideShow open(byte[] bytes) {
        try {
            return new XMLSlideShow(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException e) {
            throw new TemplateException("Could not read file as a .pptx template (" + e.getClass().getSimpleName() + ")");
        }
    }

    private List<XSLFTextShape> placeholders(XSLFSheet sheet) {
        List<XSLFTextShape> list = new ArrayList<>();
        for (XSLFShape sh : sheet.getShapes()) {
            if (sh instanceof XSLFTextShape ts && ts.isPlaceholder()) {
                list.add(ts);
            }
        }
        return list;
    }

    private static boolean isTitle(Placeholder t) {
        return t == Placeholder.TITLE || t == Placeholder.CENTERED_TITLE;
    }

    private static boolean isBodyLike(Placeholder t) {
        return t == null || t == Placeholder.BODY || t == Placeholder.CONTENT || t == Placeholder.SUBTITLE;
    }

    private static double x(XSLFTextShape s) {
        Rectangle2D a = s.getAnchor();
        return a == null ? 0 : a.getX();
    }

    private static double y(XSLFTextShape s) {
        Rectangle2D a = s.getAnchor();
        return a == null ? 0 : a.getY();
    }

    private String layoutName(XSLFSlideLayout l) {
        String name = l.getXmlObject().getCSld().getName();
        return (name == null || name.isBlank()) ? String.valueOf(l.getType()) : name;
    }

    /**
     * Writes lines into a placeholder at XML level, keeping the first paragraph's formatting.
     * POI's setText()/clearText() crash (XmlValueDisconnectedException) on placeholders containing line breaks.
     */
    private void setParagraphs(XSLFTextShape ph, List<String> lines) {
        var existing = SlideText.xmlParagraphs(ph);
        if (existing.isEmpty()) {
            for (String line : lines) {
                SlideText.setText(ph.addNewTextParagraph().getXmlObject(), line);
            }
            return;
        }
        var first = existing.get(0);
        var rest = existing.subList(1, existing.size());
        SlideText.setText(first, lines.isEmpty() ? "" : lines.get(0));
        var anchor = first;
        for (int i = 1; i < lines.size(); i++) {
            anchor = SlideText.insertAfter(anchor, lines.get(i));
        }
        rest.forEach(SlideText::remove);
    }

    private void addTextBox(XSLFSlide s, List<String> lines, double x, double y, double w, double h,
                            double fontSize, boolean bold) {
        XSLFTextBox tb = s.createTextBox();
        tb.setAnchor(new Rectangle2D.Double(x, y, w, h));
        tb.setWordWrap(true);
        tb.clearText();
        for (String line : lines) {
            var p = tb.addNewTextParagraph().getXmlObject();
            SlideText.setText(p, line);
            SlideText.style(p, null, fontSize, null, null, null, bold);
        }
    }

    private void writeNotes(XMLSlideShow ppt, XSLFSlide s, String notes) {
        if (notes == null || notes.isBlank()) {
            return;
        }
        XSLFNotes n = ppt.getNotesSlide(s);
        for (XSLFTextShape ph : placeholders(n)) {
            if (ph.getTextType() == Placeholder.BODY) {
                ph.setText(notes);
                return;
            }
        }
    }
}
