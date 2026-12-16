package com.st.deckpilot.render;

import com.st.deckpilot.deck.Deck;
import com.st.deckpilot.deck.RichText;
import org.apache.poi.sl.usermodel.ShapeType;
import org.apache.poi.sl.usermodel.TextParagraph;
import org.apache.poi.xslf.usermodel.SlideLayout;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFAutoShape;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextRun;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * Deck JSON + theme -> .pptx bytes (16:9, 960x540 pt). Blank layout, shapes placed manually.
 * Titles and bullets may contain inline markup (bold, italic, underline, strike); each slide's style overrides the
 * theme's fonts, sizes, colors, alignment, line spacing and background.
 */
@Component
public class PptxRenderer {

    private static final double W = 960;
    private static final double H = 540;
    private static final double MARGIN = 56;

    /** Text settings for one slide after applying deck font and slide style over the theme. */
    private record Fx(Theme t, String titleFont, Double titleSize, Color titleColor, TextParagraph.TextAlign titleAlign,
                      String bodyFont, Double bodySize, Color bodyColor, TextParagraph.TextAlign bodyAlign,
                      Double lineSpacing) {

        double title(double dflt) {
            return titleSize != null ? titleSize : dflt;
        }

        double body(double dflt) {
            return bodySize != null ? bodySize : dflt;
        }

        Color titleColor(Color dflt) {
            return titleColor != null ? titleColor : dflt;
        }

        Color bodyColor(Color dflt) {
            return bodyColor != null ? bodyColor : dflt;
        }

        TextParagraph.TextAlign titleAlign(TextParagraph.TextAlign dflt) {
            return titleAlign != null ? titleAlign : dflt;
        }

        TextParagraph.TextAlign bodyAlign(TextParagraph.TextAlign dflt) {
            return bodyAlign != null ? bodyAlign : dflt;
        }
    }

    public byte[] render(Deck deck) throws IOException {
        Theme theme = Themes.get(deck.meta().themeId());
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ppt.setPageSize(new Dimension((int) W, (int) H));
            int total = deck.slides().size();
            for (int i = 0; i < total; i++) {
                addSlide(ppt, deck, deck.slides().get(i), theme, i + 1, total);
            }
            ppt.write(out);
            return out.toByteArray();
        }
    }

    private void addSlide(XMLSlideShow ppt, Deck deck, Deck.Slide slide, Theme t, int index, int total) {
        XSLFSlide s = ppt.createSlide(ppt.getSlideMasters().get(0).getLayout(SlideLayout.BLANK));
        Deck.Style st = slide.style();
        Color bg = color(st.background());
        s.getBackground().setFillColor(bg != null ? bg : t.background());

        String deckFont = deck.meta().font();
        Fx fx = new Fx(t,
                first(st.titleFont(), deckFont, t.headingFont()), st.titleSize(), color(st.titleColor()),
                align(st.titleAlign()),
                first(st.bodyFont(), deckFont, t.bodyFont()), st.bodySize(), color(st.bodyColor()), align(st.bodyAlign()),
                st.lineSpacing());

        switch (slide.layout()) {
            case "title", "closing" -> titleLayout(s, slide, fx);
            case "two_column" -> twoColumnLayout(s, slide, fx);
            case "quote" -> quoteLayout(s, slide, fx);
            case "image_left" -> imageLeftLayout(s, slide, fx);
            default -> bulletsLayout(s, slide, fx);
        }

        if (!"title".equals(slide.layout())) {
            footer(s, deck.meta().title(), index, total, t, first(deckFont, t.bodyFont()));
        }
        writeNotes(ppt, s, slide.notes());
    }

    // ---- layouts ----

    private void titleLayout(XSLFSlide s, Deck.Slide slide, Fx fx) {
        Theme t = fx.t();
        rect(s, 0, 0, 14, H, t.accent());
        text(s, slide.title(), MARGIN + 20, 170, W - 2 * MARGIN - 20, 120, fx.title(44), true, false,
                fx.titleColor(t.title()), fx.titleFont(), fx.titleAlign(TextParagraph.TextAlign.LEFT), null);
        if (!slide.bullets().isEmpty()) {
            text(s, String.join("\n", slide.bullets()), MARGIN + 20, 300, W - 2 * MARGIN - 20, 100, fx.body(20), false,
                    false, fx.bodyColor(t.muted()), fx.bodyFont(), fx.bodyAlign(TextParagraph.TextAlign.LEFT),
                    fx.lineSpacing());
        }
    }

    private void bulletsLayout(XSLFSlide s, Deck.Slide slide, Fx fx) {
        heading(s, slide.title(), fx, MARGIN, W - 2 * MARGIN);
        bullets(s, slide.bullets(), MARGIN, 140, W - 2 * MARGIN, H - 140 - 60, fx.body(24), fx);
    }

    private void twoColumnLayout(XSLFSlide s, Deck.Slide slide, Fx fx) {
        heading(s, slide.title(), fx, MARGIN, W - 2 * MARGIN);
        List<String> b = slide.bullets();
        int mid = (b.size() + 1) / 2;
        double colW = (W - 2 * MARGIN - 32) / 2;
        bullets(s, b.subList(0, mid), MARGIN, 140, colW, H - 200, fx.body(22), fx);
        bullets(s, b.subList(mid, b.size()), MARGIN + colW + 32, 140, colW, H - 200, fx.body(22), fx);
    }

    private void quoteLayout(XSLFSlide s, Deck.Slide slide, Fx fx) {
        Theme t = fx.t();
        text(s, slide.title(), MARGIN, 60, W - 2 * MARGIN, 50, fx.title(20), true, false, fx.titleColor(t.accent()),
                fx.titleFont(), fx.titleAlign(TextParagraph.TextAlign.LEFT), null);
        String quote = slide.bullets().isEmpty() ? "" : "“" + slide.bullets().get(0) + "”";
        text(s, quote, MARGIN + 30, 160, W - 2 * MARGIN - 60, 240, fx.body(34), false, true, fx.bodyColor(t.title()),
                fx.bodyFont(), fx.bodyAlign(TextParagraph.TextAlign.CENTER), fx.lineSpacing());
    }

    /** Image support arrives in a later week; for now a labeled placeholder box. */
    private void imageLeftLayout(XSLFSlide s, Deck.Slide slide, Fx fx) {
        Theme t = fx.t();
        heading(s, slide.title(), fx, MARGIN, W - 2 * MARGIN);
        double imgW = 300;
        rect(s, MARGIN, 140, imgW, H - 200, t.muted());
        String label = slide.image() != null ? "[image: " + slide.image().keyword() + "]" : "[image]";
        text(s, RichText.escape(label), MARGIN, 140 + (H - 200) / 2 - 15, imgW, 30, 14, false, false, t.background(),
                fx.bodyFont(), TextParagraph.TextAlign.CENTER, null);
        bullets(s, slide.bullets(), MARGIN + imgW + 32, 140, W - 2 * MARGIN - imgW - 32, H - 200, fx.body(22), fx);
    }

    // ---- building blocks ----

    private void heading(XSLFSlide s, String title, Fx fx, double x, double w) {
        Theme t = fx.t();
        TextParagraph.TextAlign a = fx.titleAlign(TextParagraph.TextAlign.LEFT);
        text(s, title, x, 44, w, 60, fx.title(32), true, false, fx.titleColor(t.title()), fx.titleFont(), a, null);
        double ruleX = switch (a) {
            case CENTER -> x + (w - 72) / 2;
            case RIGHT -> x + w - 72;
            default -> x;
        };
        rect(s, ruleX, 108, 72, 4, t.accent());
    }

    private void bullets(XSLFSlide s, List<String> items, double x, double y, double w, double h, double size, Fx fx) {
        if (items.isEmpty()) {
            return;
        }
        Theme t = fx.t();
        XSLFTextBox tb = s.createTextBox();
        tb.setAnchor(new Rectangle2D.Double(x, y, w, h));
        tb.setWordWrap(true);
        tb.clearText();
        for (String item : items) {
            XSLFTextParagraph p = tb.addNewTextParagraph();
            p.setBullet(true);
            p.setBulletCharacter("•");
            p.setBulletFontColor(t.accent());
            p.setLeftMargin(22d);
            p.setIndent(-22d);
            p.setSpaceAfter(12d);
            p.setTextAlign(fx.bodyAlign(TextParagraph.TextAlign.LEFT));
            if (fx.lineSpacing() != null) {
                p.setLineSpacing(fx.lineSpacing() * 100);
            }
            addRuns(p, item, size, false, false, fx.bodyColor(t.text()), fx.bodyFont());
        }
    }

    private void text(XSLFSlide s, String content, double x, double y, double w, double h, double size,
                      boolean bold, boolean italic, Color color, String font, TextParagraph.TextAlign align,
                      Double lineSpacing) {
        XSLFTextBox tb = s.createTextBox();
        tb.setAnchor(new Rectangle2D.Double(x, y, w, h));
        tb.setWordWrap(true);
        tb.clearText();
        for (String line : content.split("\n")) {
            XSLFTextParagraph p = tb.addNewTextParagraph();
            p.setTextAlign(align);
            if (lineSpacing != null) {
                p.setLineSpacing(lineSpacing * 100);
            }
            addRuns(p, line, size, bold, italic, color, font);
        }
    }

    /** One run per formatted span of the markup. bold/italic are the base style (e.g. titles are bold). */
    private static void addRuns(XSLFTextParagraph p, String markup, double size, boolean bold, boolean italic,
                                Color color, String font) {
        List<RichText.Span> spans = RichText.parse(markup);
        if (spans.isEmpty()) {
            spans = List.of(new RichText.Span("", false, false, false, false));
        }
        for (RichText.Span sp : spans) {
            XSLFTextRun r = p.addNewTextRun();
            r.setText(sp.text());
            r.setFontSize(size);
            r.setBold(bold || sp.bold());
            r.setItalic(italic || sp.italic());
            if (sp.underline()) {
                r.setUnderlined(true);
            }
            if (sp.strike()) {
                r.setStrikethrough(true);
            }
            r.setFontColor(color);
            r.setFontFamily(font);
        }
    }

    private XSLFAutoShape rect(XSLFSlide s, double x, double y, double w, double h, Color fill) {
        XSLFAutoShape shape = s.createAutoShape();
        shape.setShapeType(ShapeType.RECT);
        shape.setAnchor(new Rectangle2D.Double(x, y, w, h));
        shape.setFillColor(fill);
        shape.setLineColor(null);
        return shape;
    }

    private void footer(XSLFSlide s, String deckTitle, int index, int total, Theme t, String font) {
        text(s, RichText.escape(deckTitle), MARGIN, H - 40, 600, 24, 11, false, false, t.muted(), font,
                TextParagraph.TextAlign.LEFT, null);
        text(s, index + " / " + total, W - MARGIN - 100, H - 40, 100, 24, 11, false, false, t.muted(), font,
                TextParagraph.TextAlign.RIGHT, null);
    }

    private void writeNotes(XMLSlideShow ppt, XSLFSlide s, String notes) {
        if (notes == null || notes.isBlank()) {
            return;
        }
        XSLFNotes n = ppt.getNotesSlide(s);
        for (XSLFTextShape ph : n.getPlaceholders()) {
            if (ph.getTextType() == org.apache.poi.sl.usermodel.Placeholder.BODY) {
                ph.setText(notes);
                return;
            }
        }
    }

    // ---- style helpers (shared with TemplateRenderer) ----

    static Color color(String hex) {
        if (hex == null || !hex.matches("^#[0-9A-Fa-f]{6}$")) {
            return null;
        }
        return new Color(Integer.parseInt(hex.substring(1), 16));
    }

    static TextParagraph.TextAlign align(String a) {
        if (a == null) {
            return null;
        }
        return switch (a) {
            case "center" -> TextParagraph.TextAlign.CENTER;
            case "right" -> TextParagraph.TextAlign.RIGHT;
            case "left" -> TextParagraph.TextAlign.LEFT;
            default -> null;
        };
    }

    private static String first(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }
}
