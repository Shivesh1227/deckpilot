package com.st.deckpilot.render;

import com.st.deckpilot.deck.Deck;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.SlideLayout;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads an existing .pptx into a Deck for the editor. Each slide remembers its original slide number
 * ({@code source}) so that {@link TemplateRenderer#renderInPlace} can keep the original slide (design, images,
 * charts) and only write back the text the user changed.
 */
@Component
public class PptxImporter {

    public record Result(Deck deck, List<String> warnings) {
    }

    private static final int MAX_SLIDES = 30;
    private static final int MAX_DECK_TITLE = 100;
    private static final String ID_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    public Result importDeck(byte[] bytes, String filename) {
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
            List<String> warnings = new ArrayList<>();
            List<XSLFSlide> source = ppt.getSlides();
            if (source.isEmpty()) {
                throw new TemplateException("This presentation has no slides to edit");
            }
            if (source.size() > MAX_SLIDES) {
                warnings.add("The file has " + source.size() + " slides. Only the first " + MAX_SLIDES
                        + " were opened; the rest are dropped on download.");
            }
            int total = Math.min(source.size(), MAX_SLIDES);

            List<Deck.Slide> slides = new ArrayList<>();
            for (int i = 0; i < total; i++) {
                slides.add(readSlide(source.get(i), i, total, warnings));
            }

            String title = slides.get(0).title();
            if (title.matches("Slide \\d+")) {
                title = baseName(filename);
            }
            Deck.Meta meta = new Deck.Meta(SlideText.cut(title, MAX_DECK_TITLE), "en", "explainer", "clean", null);
            return new Result(new Deck(1, "d_" + randomId(8), 0, meta, slides), warnings);
        } catch (TemplateException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new TemplateException("Could not read file as a .pptx (" + e.getClass().getSimpleName() + ")");
        }
    }

    private Deck.Slide readSlide(XSLFSlide s, int index, int total, List<String> warnings) {
        int n = index + 1;
        SlideText.Extracted ex = SlideText.extract(s);
        SlideText.View v = SlideText.view(ex, s, n);

        if (ex.lines().size() > SlideText.MAX_BULLETS) {
            warnings.add("Slide " + n + ": has " + ex.lines().size() + " text lines. The first "
                    + SlideText.MAX_BULLETS + " are editable here, the rest stay unchanged.");
        }
        if (v.trimmed()) {
            warnings.add("Slide " + n + ": some long text is shortened in the editor. It stays complete in the file"
                    + " unless you edit it.");
        }
        if (ex.skipped() > 0) {
            warnings.add("Slide " + n + ": " + ex.skipped() + " image/chart/table item(s) are kept in the file"
                    + " but cannot be edited here.");
        }
        return new Deck.Slide("s_" + randomId(8), guessLayout(s, index, total), v.title(), v.bullets(), v.notes(),
                null, null, n);
    }

    private String guessLayout(XSLFSlide s, int index, int total) {
        SlideLayout type = s.getSlideLayout() == null ? null : s.getSlideLayout().getType();
        boolean centeredTitle = false;
        for (XSLFShape sh : s.getShapes()) {
            if (sh instanceof XSLFTextShape ts && ts.isPlaceholder()
                    && ts.getTextType() == Placeholder.CENTERED_TITLE) {
                centeredTitle = true;
            }
        }
        if (type == SlideLayout.TITLE || centeredTitle) {
            return index == total - 1 && total > 1 ? "closing" : "title";
        }
        if (type == SlideLayout.TWO_OBJ || type == SlideLayout.TWO_TX_TWO_OBJ) {
            return "two_column";
        }
        return "bullets";
    }

    private static String baseName(String filename) {
        String name = filename == null ? "" : filename.trim();
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        return name.isEmpty() ? "Imported deck" : name;
    }

    private static String randomId(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(ID_CHARS.charAt(RANDOM.nextInt(ID_CHARS.length())));
        }
        return sb.toString();
    }
}
