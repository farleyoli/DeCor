package fso.decor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class AnkiMediaCleanerTest {
    // Two 128-character SHA-512 hex hashes, as DeCor uses to identify PDFs.
    private static final String USED = "a".repeat(64) + "0123456789abcdef".repeat(4);
    private static final String UNUSED = "b".repeat(64) + "fedcba9876543210".repeat(4);

    // Names as stored in Anki: the last 50 characters of the local file name.
    private static String ankiName(String localName) {
        return localName.length() > 50 ? localName.substring(localName.length() - 50) : localName;
    }

    private static String pageImage(String hash, int page) {
        return ankiName(String.format("%s_%07d.jpg", hash, page));
    }

    private static String questionImage(String hash, long timestamp) {
        return ankiName(hash + "_q_" + timestamp + ".jpg");
    }

    private static String bookKey(String hash) {
        return hash.substring(hash.length() - AnkiMediaCleaner.BOOK_KEY_LENGTH);
    }

    @Test
    void imageNamesMatchTheFormatUsedForAnki() {
        assertEquals(50, pageImage(USED, 3).length());
        assertEquals(50, questionImage(USED, 1765500000000L).length());
        assertEquals(bookKey(USED), AnkiMediaCleaner.bookKeyOfImage(pageImage(USED, 3)));
        assertEquals(bookKey(USED), AnkiMediaCleaner.bookKeyOfImage(questionImage(USED, 1765500000000L)));
    }

    @Test
    void deletesImagesOfBooksWithoutCardsAndKeepsBooksWithCards() {
        List<String> media = List.of(
                pageImage(USED, 0), pageImage(USED, 1), questionImage(USED, 1765500000000L),
                pageImage(UNUSED, 0), pageImage(UNUSED, 7), questionImage(UNUSED, 1765500000001L));

        AnkiMediaCleaner.Plan plan = AnkiMediaCleaner.plan(media, List.of(USED + "_3", USED + "_4"));

        assertEquals(Set.of(bookKey(UNUSED)), plan.unusedImagesByBook.keySet());
        assertEquals(Set.of(pageImage(UNUSED, 0), pageImage(UNUSED, 7), questionImage(UNUSED, 1765500000001L)),
                new HashSet<>(plan.filesToDelete()));
        assertEquals(3, plan.keptImages);
        assertEquals(1, plan.keptBooks);
    }

    @Test
    void neverTouchesMediaThatIsNotADeCorImage() {
        List<String> media = List.of(
                "paste-303628418023425.jpg",
                "a7607667523799dee8aeff112f5cb214.jpg",
                "0000304D_0631.jpg",
                "hist_2_2_escriba.jpg",
                bookKey(UNUSED) + "_0000001.png",
                "ABCDEF" + pageImage(UNUSED, 1).substring(6).toUpperCase(Locale.ROOT));

        AnkiMediaCleaner.Plan plan = AnkiMediaCleaner.plan(media, List.of());

        assertTrue(plan.isEmpty());
        assertEquals(0, plan.keptImages);
    }

    @Test
    void withNoCardsAtAllEveryDeCorImageIsUnused() {
        List<String> media = List.of(pageImage(USED, 0), pageImage(UNUSED, 0), "paste-1.jpg");

        AnkiMediaCleaner.Plan plan = AnkiMediaCleaner.plan(media, List.of());

        assertEquals(Set.of(pageImage(USED, 0), pageImage(UNUSED, 0)), new HashSet<>(plan.filesToDelete()));
    }

    @Test
    void cardKeyEditedInAnkiStillKeepsItsBook() {
        List<String> media = List.of(pageImage(USED, 0));

        AnkiMediaCleaner.Plan plan = AnkiMediaCleaner.plan(media, List.of("<div>" + USED.toUpperCase(Locale.ROOT) + "_12</div>"));

        assertTrue(plan.isEmpty());
        assertEquals(1, plan.keptImages);
    }

    @Test
    void largestBookIsListedFirst() {
        String small = "c".repeat(128);
        List<String> media = List.of(pageImage(small, 0), pageImage(UNUSED, 0), pageImage(UNUSED, 1));

        AnkiMediaCleaner.Plan plan = AnkiMediaCleaner.plan(media, List.of());

        assertEquals(List.of(bookKey(UNUSED), bookKey(small)), new ArrayList<>(plan.unusedImagesByBook.keySet()));
    }

    @Test
    void localBookNamesPreferPdfNameOverDeckName(@TempDir File tmp) throws Exception {
        File pdfFolder = new File(tmp, "pdf-files");
        File imageFolder = new File(tmp, "images");
        assertTrue(pdfFolder.mkdir());
        assertTrue(imageFolder.mkdir());

        File pdf = new File(pdfFolder, "notes.pdf");
        Files.writeString(pdf.toPath(), "not really a pdf");
        String pdfHash = PdfManager.sha512Of(pdf);
        Files.writeString(new File(imageFolder, pdfHash + ".deckname").toPath(), "Some::Deck");
        Files.writeString(new File(imageFolder, UNUSED + ".deckname").toPath(), "Old::Deck\n");

        Map<String, String> names = AnkiMediaCleaner.localBookNames(pdfFolder, imageFolder);

        assertEquals("notes.pdf", names.get(bookKey(pdfHash)));
        assertEquals("Anki deck \"Old::Deck\"", names.get(bookKey(UNUSED)));
        assertFalse(names.containsKey(bookKey(USED)));
    }
}
