package fso.decor;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.*;

class PdfManagerTest {
    private static final int PAGES = 12;
    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    @TempDir
    File tmp;

    // Creates a PDF whose pages use an embedded CID TrueType font (Identity-H), the same kind of font
    // that was garbled when pages were rendered from several threads at once.
    private File createPdf() throws Exception {
        File pdf = new File(tmp, "fonts.pdf");
        try (PDDocument doc = new PDDocument(); InputStream ttf = PDDocument.class.getResourceAsStream(FONT)) {
            PDType0Font font = PDType0Font.load(doc, ttf);
            for (int p = 0; p < PAGES; p++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, 11);
                    cs.setLeading(14);
                    cs.newLineAtOffset(40, 740);
                    for (int line = 0; line < 45; line++) {
                        cs.showText("Page " + p + " line " + line + ": Newton's method, the secant method, differ after iterations.");
                        cs.newLine();
                    }
                    cs.endText();
                }
            }
            doc.save(pdf);
        }
        return pdf;
    }

    @Test
    void concurrentRenderingMatchesSequentialRendering() throws Exception {
        File pdf = createPdf();
        File sequentialDir = new File(tmp, "sequential");
        File concurrentDir = new File(tmp, "concurrent");
        assertTrue(sequentialDir.mkdir());
        assertTrue(concurrentDir.mkdir());

        PdfManager sequential = new PdfManager(pdf, sequentialDir);
        for (int p = 0; p < PAGES; p++)
            assertNotNull(sequential.getPage(p));

        // Same pattern as MainContainer's viewport listener: one thread per page, sharing one PdfManager.
        PdfManager concurrent = new PdfManager(pdf, concurrentDir);
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int p = 0; p < PAGES; p++) {
            final int page = p;
            Thread t = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                concurrent.getPage(page);
            });
            t.start();
            threads.add(t);
        }
        start.countDown();
        for (Thread t : threads)
            t.join();

        for (int p = 0; p < PAGES; p++) {
            File expected = sequential.getImageFile(p);
            File actual = concurrent.getImageFile(p);
            assertTrue(actual.exists(), "page " + p + " was not rendered");
            assertArrayEquals(Files.readAllBytes(expected.toPath()), Files.readAllBytes(actual.toPath()),
                    "page " + p + " rendered differently when rendered concurrently");
        }
    }

    @Test
    void renderingLeavesNoTemporaryFiles() throws Exception {
        File pdf = createPdf();
        File dir = new File(tmp, "out");
        assertTrue(dir.mkdir());

        PdfManager manager = new PdfManager(pdf, dir);
        manager.getPage(0);

        String[] names = dir.list();
        assertNotNull(names);
        assertEquals(1, names.length);
        assertTrue(names[0].endsWith("_0000000.jpg"));
    }
}
