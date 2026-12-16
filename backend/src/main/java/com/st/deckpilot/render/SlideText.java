package com.st.deckpilot.render;

import com.st.deckpilot.deck.RichText;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.sl.usermodel.TextParagraph;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.xmlbeans.QNameSet;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.drawingml.x2006.main.CTRegularTextRun;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTextCharacterProperties;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTextField;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTextFont;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTextLineBreak;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTextParagraph;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTextParagraphProperties;
import org.openxmlformats.schemas.drawingml.x2006.main.STTextAlignType;
import org.openxmlformats.schemas.drawingml.x2006.main.STTextStrikeType;
import org.openxmlformats.schemas.drawingml.x2006.main.STTextUnderlineType;
import org.openxmlformats.schemas.presentationml.x2006.main.CTShape;

import javax.xml.namespace.QName;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * Reading the editable text of an existing slide and writing changes back into it, at XML level.
 * (POI's XSLFTextParagraph objects cache their runs; after XML edits they go stale and crash.)
 * Text is exchanged as RichText markup. Formatting that is the same across a whole paragraph belongs to the design
 * and is not turned into markers; only mixed formatting (a bold word in a plain line) is.
 * The importer and the in-place renderer both use {@link #extract}, so line positions always match.
 */
final class SlideText {

    static final int MAX_BULLETS = 5;
    static final int MAX_TITLE = 70;
    static final int MAX_BULLET = 140;
    static final int MAX_NOTES = 600;

    private static final QName P = new QName("http://schemas.openxmlformats.org/drawingml/2006/main", "p");

    /** text is RichText markup. */
    record Para(XSLFTextShape shape, CTTextParagraph xml, String text) {
    }

    /** title: paragraphs that make up the title; lines: all other text lines in reading order. */
    record Extracted(List<Para> title, List<Para> lines, int skipped) {
    }

    /** What the editor sees for a slide (trimmed to the deck limits). */
    record View(String title, List<String> bullets, String notes, boolean trimmed) {
    }

    private SlideText() {
    }

    static Extracted extract(XSLFSlide s) {
        List<Para> title = new ArrayList<>();
        List<Para> lines = new ArrayList<>();
        int skipped = 0;
        for (XSLFShape sh : s.getShapes()) {
            if (!(sh instanceof XSLFTextShape ts)) {
                skipped++;
                continue;
            }
            Placeholder ph = ts.isPlaceholder() ? ts.getTextType() : null;
            if (ph == Placeholder.SLIDE_NUMBER || ph == Placeholder.FOOTER || ph == Placeholder.DATETIME) {
                continue;
            }
            List<Para> paras = paragraphs(ts);
            boolean isTitle = ph == Placeholder.TITLE || ph == Placeholder.CENTERED_TITLE;
            if (isTitle && title.isEmpty() && !paras.isEmpty()) {
                title.addAll(paras);
            } else {
                lines.addAll(paras);
            }
        }
        if (title.isEmpty() && !lines.isEmpty()) {
            title.add(lines.remove(0));
        }
        return new Extracted(title, lines, skipped);
    }

    static View view(Extracted ex, XSLFSlide s, int slideNumber) {
        boolean trimmed = false;
        String title = ex.title().isEmpty() ? "Slide " + slideNumber
                : String.join(" ", ex.title().stream().map(Para::text).toList());
        String plainTitle = RichText.plain(title);
        if (plainTitle.length() > MAX_TITLE || title.length() > 120) {
            trimmed = true;
            title = RichText.escape(cut(plainTitle, MAX_TITLE));
        }
        List<String> bullets = new ArrayList<>();
        for (int i = 0; i < Math.min(MAX_BULLETS, ex.lines().size()); i++) {
            String t = ex.lines().get(i).text();
            String plain = RichText.plain(t);
            if (plain.length() > MAX_BULLET || t.length() > 220) {
                trimmed = true;
                t = RichText.escape(cut(plain, MAX_BULLET));
            }
            bullets.add(t);
        }
        String notes = readNotes(s);
        if (notes != null && notes.length() > MAX_NOTES) {
            trimmed = true;
            notes = cut(notes, MAX_NOTES);
        }
        return new View(title, bullets, notes, trimmed);
    }

    static String readNotes(XSLFSlide s) {
        XSLFNotes notes = s.getNotes();
        if (notes == null) {
            return null;
        }
        XSLFTextShape body = notesBody(notes);
        if (body == null) {
            return null;
        }
        List<String> lines = new ArrayList<>();
        for (CTTextParagraph p : xmlParagraphs(body)) {
            String t = clean(plainText(p));
            if (!t.isEmpty()) {
                lines.add(t);
            }
        }
        String t = String.join("\n", lines);
        return t.isEmpty() ? null : t;
    }

    static XSLFTextShape notesBody(XSLFNotes notes) {
        for (XSLFShape sh : notes.getShapes()) {
            if (sh instanceof XSLFTextShape ts && ts.isPlaceholder() && ts.getTextType() == Placeholder.BODY) {
                return ts;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- reading

    static List<Para> paragraphs(XSLFTextShape ts) {
        List<Para> out = new ArrayList<>();
        for (CTTextParagraph p : xmlParagraphs(ts)) {
            String t = markup(p).trim();
            if (!RichText.plain(t).isBlank()) {
                out.add(new Para(ts, p, t));
            }
        }
        return out;
    }

    static List<CTTextParagraph> xmlParagraphs(XSLFTextShape ts) {
        if (ts.getXmlObject() instanceof CTShape sp && sp.isSetTxBody()) {
            return List.of(sp.getTxBody().getPArray());
        }
        return List.of();
    }

    private record Piece(String text, CTTextCharacterProperties rPr) {
    }

    /** Runs, fields and line breaks of a paragraph, in document order. */
    private static List<Piece> pieces(CTTextParagraph p) {
        List<Piece> out = new ArrayList<>();
        for (XmlObject child : p.selectChildren(QNameSet.ALL)) {
            if (child instanceof CTRegularTextRun r) {
                out.add(new Piece(clean(r.getT()), r.isSetRPr() ? r.getRPr() : null));
            } else if (child instanceof CTTextField f) {
                out.add(new Piece(clean(f.isSetT() ? f.getT() : ""), f.isSetRPr() ? f.getRPr() : null));
            } else if (child instanceof CTTextLineBreak) {
                out.add(new Piece(" ", null));
            }
        }
        return out;
    }

    private static String plainText(CTTextParagraph p) {
        StringBuilder sb = new StringBuilder();
        for (Piece pc : pieces(p)) {
            sb.append(pc.text());
        }
        return sb.toString();
    }

    /** Markup of a paragraph; a flag is kept only where it is mixed inside the paragraph. */
    static String markup(CTTextParagraph p) {
        List<Piece> pieces = pieces(p);
        boolean mixB = mixed(pieces, 0), mixI = mixed(pieces, 1), mixU = mixed(pieces, 2), mixS = mixed(pieces, 3);
        List<RichText.Span> spans = new ArrayList<>();
        for (Piece pc : pieces) {
            spans.add(new RichText.Span(pc.text(), mixB && flag(pc.rPr(), 0), mixI && flag(pc.rPr(), 1),
                    mixU && flag(pc.rPr(), 2), mixS && flag(pc.rPr(), 3)));
        }
        return RichText.toMarkup(spans);
    }

    private static boolean mixed(List<Piece> pieces, int which) {
        boolean on = false, off = false;
        for (Piece pc : pieces) {
            if (pc.text().isBlank()) {
                continue;
            }
            if (flag(pc.rPr(), which)) {
                on = true;
            } else {
                off = true;
            }
        }
        return on && off;
    }

    /** which: 0 bold, 1 italic, 2 underline, 3 strike. Only explicit run formatting counts. */
    private static boolean flag(CTTextCharacterProperties r, int which) {
        if (r == null) {
            return false;
        }
        return switch (which) {
            case 0 -> r.isSetB() && r.getB();
            case 1 -> r.isSetI() && r.getI();
            case 2 -> r.isSetU() && r.getU() != STTextUnderlineType.NONE;
            default -> r.isSetStrike() && r.getStrike() != STTextStrikeType.NO_STRIKE;
        };
    }

    // ---------------------------------------------------------------- writing

    /**
     * Replace the paragraph text with markup. Paragraph properties and the first run's formatting (font, size,
     * color) are kept. A flag on across the whole original paragraph (e.g. a bold design) stays on.
     */
    static void setText(CTTextParagraph p, String markup) {
        List<Piece> old = pieces(p);
        CTTextCharacterProperties base = null;
        if (p.sizeOfRArray() > 0 && p.getRArray(0).isSetRPr()) {
            base = (CTTextCharacterProperties) p.getRArray(0).getRPr().copy();
        } else if (p.isSetEndParaRPr()) {
            base = (CTTextCharacterProperties) p.getEndParaRPr().copy();
        }
        boolean[] keep = new boolean[4];
        for (int w = 0; w < 4; w++) {
            keep[w] = allOn(old, w);
        }
        while (p.sizeOfBrArray() > 0) {
            p.removeBr(0);
        }
        while (p.sizeOfFldArray() > 0) {
            p.removeFld(0);
        }
        while (p.sizeOfRArray() > 0) {
            p.removeR(0);
        }
        List<RichText.Span> spans = RichText.parse(markup);
        if (spans.isEmpty()) {
            spans = List.of(new RichText.Span("", false, false, false, false));
        }
        for (RichText.Span sp : spans) {
            CTRegularTextRun r = p.addNewR();
            if (base != null) {
                r.setRPr(base);
            }
            set(r, 0, sp.bold(), keep[0]);
            set(r, 1, sp.italic(), keep[1]);
            set(r, 2, sp.underline(), keep[2]);
            set(r, 3, sp.strike(), keep[3]);
            r.setT(sp.text());
        }
    }

    private static boolean allOn(List<Piece> pieces, int which) {
        boolean any = false;
        for (Piece pc : pieces) {
            if (pc.text().isBlank()) {
                continue;
            }
            if (!flag(pc.rPr(), which)) {
                return false;
            }
            any = true;
        }
        return any;
    }

    private static void set(CTRegularTextRun r, int which, boolean on, boolean keepDesign) {
        CTTextCharacterProperties rp = r.isSetRPr() ? r.getRPr() : null;
        if (on) {
            if (rp == null) {
                rp = r.addNewRPr();
            }
            switch (which) {
                case 0 -> rp.setB(true);
                case 1 -> rp.setI(true);
                case 2 -> rp.setU(STTextUnderlineType.SNG);
                default -> rp.setStrike(STTextStrikeType.SNG_STRIKE);
            }
        } else if (!keepDesign && flag(rp, which)) {
            switch (which) {
                case 0 -> rp.setB(false);
                case 1 -> rp.setI(false);
                case 2 -> rp.setU(STTextUnderlineType.NONE);
                default -> rp.setStrike(STTextStrikeType.NO_STRIKE);
            }
        }
    }

    /** Insert a copy of {@code after} (same formatting) right after it, with new text. Returns the new paragraph. */
    static CTTextParagraph insertAfter(CTTextParagraph after, String markup) {
        try (XmlCursor dst = after.newCursor(); XmlCursor src = after.newCursor()) {
            dst.toEndToken();
            dst.toNextToken();
            src.copyXml(dst);
            dst.toPrevSibling();
            CTTextParagraph created = (CTTextParagraph) dst.getObject();
            setText(created, markup);
            return created;
        }
    }

    /** Remove a paragraph; the last paragraph of a text body is emptied instead (a body needs one). */
    static void remove(CTTextParagraph p) {
        int siblings;
        try (XmlCursor parent = p.newCursor()) {
            parent.toParent();
            siblings = parent.getObject().selectChildren(P).length;
        }
        if (siblings > 1) {
            try (XmlCursor c = p.newCursor()) {
                c.removeXml();
            }
        } else {
            setText(p, "");
        }
    }

    /** Applies the given (non-null) text settings to a paragraph and all its runs. */
    static void style(CTTextParagraph p, String font, Double size, Color color, TextParagraph.TextAlign align,
                      Double lineSpacing, boolean bold) {
        if (align != null || lineSpacing != null) {
            CTTextParagraphProperties pp = p.isSetPPr() ? p.getPPr() : p.addNewPPr();
            if (align != null) {
                pp.setAlgn(switch (align) {
                    case CENTER -> STTextAlignType.CTR;
                    case RIGHT -> STTextAlignType.R;
                    default -> STTextAlignType.L;
                });
            }
            if (lineSpacing != null) {
                if (pp.isSetLnSpc()) {
                    pp.unsetLnSpc();
                }
                pp.addNewLnSpc().addNewSpcPct().setVal((int) Math.round(lineSpacing * 100_000));
            }
        }
        for (CTRegularTextRun r : p.getRArray()) {
            CTTextCharacterProperties rp = r.isSetRPr() ? r.getRPr() : r.addNewRPr();
            if (bold && !rp.isSetB()) {
                rp.setB(true);
            }
            if (size != null) {
                rp.setSz((int) Math.round(size * 100));
            }
            if (font != null) {
                typeface(rp.isSetLatin() ? rp.getLatin() : rp.addNewLatin(), font);
                typeface(rp.isSetCs() ? rp.getCs() : rp.addNewCs(), font); // Devanagari uses the complex-script font
            }
            if (color != null) {
                if (rp.isSetGradFill()) {
                    rp.unsetGradFill();
                }
                if (rp.isSetNoFill()) {
                    rp.unsetNoFill();
                }
                if (rp.isSetSolidFill()) {
                    rp.unsetSolidFill();
                }
                rp.addNewSolidFill().addNewSrgbClr()
                        .setVal(new byte[]{(byte) color.getRed(), (byte) color.getGreen(), (byte) color.getBlue()});
            }
        }
    }

    private static void typeface(CTTextFont f, String font) {
        f.setTypeface(font);
    }

    // ---------------------------------------------------------------- helpers

    static String clean(String s) {
        return s == null ? "" : s.replace('\u000b', ' ').replace('\r', ' ').replace('\n', ' ');
    }

    static String cut(String s, int max) {
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max - 1).trim() + "…";
    }
}
