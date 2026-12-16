package com.st.deckpilot.render;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Turns .pptx bytes into PNG images of each slide, so the editor can show the real template design.
 * Pipeline: LibreOffice (headless) pptx -> pdf, then pdftoppm pdf -> png. Both must be installed on the server.
 */
@Component
public class PreviewService {

    private final String soffice;
    private final String pdftoppm;
    private final int dpi;
    private final long timeoutSeconds;
    // LibreOffice is heavy; don't run many conversions at once.
    private final Semaphore slots = new Semaphore(2);

    public PreviewService(@Value("${deckpilot.preview.soffice:soffice}") String soffice,
                          @Value("${deckpilot.preview.pdftoppm:pdftoppm}") String pdftoppm,
                          @Value("${deckpilot.preview.dpi:60}") int dpi,
                          @Value("${deckpilot.preview.timeout-seconds:60}") long timeoutSeconds) {
        this.soffice = soffice;
        this.pdftoppm = pdftoppm;
        this.dpi = dpi;
        this.timeoutSeconds = timeoutSeconds;
    }

    /** Returns one "data:image/png;base64,..." string per slide, in order. */
    public List<String> slideImages(byte[] pptx) throws IOException {
        if (!slots.tryAcquire()) {
            throw new PreviewException("Preview is busy, try again in a moment");
        }
        Path dir = Files.createTempDirectory("deckpilot-preview-");
        try {
            Path in = dir.resolve("deck.pptx");
            Files.write(in, pptx);

            // Separate LibreOffice profile per run, otherwise parallel runs block on the profile lock.
            run(List.of(soffice, "-env:UserInstallation=" + dir.resolve("profile").toUri(),
                    "--headless", "--convert-to", "pdf", "--outdir", dir.toString(), in.toString()), dir);
            Path pdf = dir.resolve("deck.pdf");
            if (!Files.exists(pdf)) {
                throw new PreviewException("LibreOffice did not produce a PDF");
            }

            run(List.of(pdftoppm, "-png", "-r", String.valueOf(dpi), pdf.toString(), dir.resolve("p").toString()), dir);

            List<Path> pngs;
            try (Stream<Path> files = Files.list(dir)) {
                pngs = files.filter(p -> p.getFileName().toString().matches("p-\\d+\\.png"))
                        .sorted(Comparator.comparingInt(PreviewService::pageNumber))
                        .toList();
            }
            List<String> out = new ArrayList<>();
            for (Path p : pngs) {
                out.add("data:image/png;base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(p)));
            }
            return out;
        } finally {
            slots.release();
            deleteQuietly(dir);
        }
    }

    private void run(List<String> cmd, Path dir) throws IOException {
        Process p;
        try {
            p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true)
                    .redirectOutput(dir.resolve("log.txt").toFile()).start();
        } catch (IOException e) {
            throw new PreviewException(cmd.get(0) + " is not installed on the server");
        }
        try {
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new PreviewException("Preview took too long");
            }
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new PreviewException("Preview was interrupted");
        }
        if (p.exitValue() != 0) {
            throw new PreviewException(cmd.get(0) + " failed with exit code " + p.exitValue());
        }
    }

    private static int pageNumber(Path p) {
        String n = p.getFileName().toString();
        return Integer.parseInt(n.substring(n.indexOf('-') + 1, n.lastIndexOf('.')));
    }

    private static void deleteQuietly(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // best effort
                }
            });
        } catch (IOException ignored) {
            // best effort
        }
    }

    public static class PreviewException extends RuntimeException {
        public PreviewException(String message) {
            super(message);
        }
    }
}
