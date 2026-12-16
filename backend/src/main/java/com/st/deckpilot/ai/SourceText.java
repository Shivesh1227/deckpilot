package com.st.deckpilot.ai;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Pulls plain text out of an uploaded document (PDF, DOCX, TXT, MD). */
public final class SourceText {

    private SourceText() {
    }

    public static String extract(String filename, byte[] bytes) {
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        try {
            if (name.endsWith(".pdf") || startsWith(bytes, "%PDF")) {
                try (PDDocument pdf = Loader.loadPDF(bytes)) {
                    if (pdf.isEncrypted()) {
                        throw new AiException("bad_source", "This PDF is password protected", false);
                    }
                    String text = new PDFTextStripper().getText(pdf);
                    if (text.isBlank()) {
                        throw new AiException("bad_source", "This PDF has no selectable text (it is probably a scan). "
                                + "Scanned PDFs are not supported yet.", false);
                    }
                    return text;
                }
            }
            if (name.endsWith(".docx")) {
                try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes));
                     XWPFWordExtractor ex = new XWPFWordExtractor(doc)) {
                    return ex.getText();
                }
            }
            if (name.endsWith(".doc")) {
                throw new AiException("bad_source", "Old .doc files are not supported. Save it as .docx or PDF.", false);
            }
            if (name.endsWith(".txt") || name.endsWith(".md") || name.endsWith(".markdown") || name.isEmpty()) {
                return new String(bytes, StandardCharsets.UTF_8);
            }
        } catch (AiException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new AiException("bad_source", "Could not read the file (" + e.getClass().getSimpleName() + ")", false);
        }
        throw new AiException("bad_source", "Supported files: PDF, DOCX, TXT, MD", false);
    }

    private static boolean startsWith(byte[] b, String prefix) {
        if (b.length < prefix.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (b[i] != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }
}
