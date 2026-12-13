package fso.decor;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds DeCor images in Anki's media folder that belong to books with no cards left in Anki.
 *
 * DeCor cards don't reference their page images directly: the card template builds the image names in
 * JavaScript from the note's cardKey field ("{pdfHash}_{cardId}"). Anki's own "Check Media" therefore
 * reports every DeCor page image as unused, and can't be used to clean them up. Instead, an image is
 * considered unused when no note in Anki has a cardKey for the book (PDF hash) the image belongs to.
 *
 * Image names in Anki are the last 50 characters of the local file name, so they only contain a suffix
 * of the 128-character PDF hash:
 *   page images      {last 38 hash chars}_{page:07d}.jpg
 *   question images  {last 30 hash chars}_q_{timestamp}.jpg
 * Books are identified by the last 30 hash characters, which both kinds of image contain.
 */
public class AnkiMediaCleaner {
    static final int BOOK_KEY_LENGTH = 30;
    private static final Pattern PAGE_IMAGE = Pattern.compile("^([0-9a-f]{38})_\\d{7}\\.jpg$");
    private static final Pattern QUESTION_IMAGE = Pattern.compile("^([0-9a-f]{30})_q_\\d+\\.jpg$");
    private static final Pattern HASH_IN_CARD_KEY = Pattern.compile("[0-9a-fA-F]{" + BOOK_KEY_LENGTH + ",}");

    public static class Plan {
        /** Book key -> its image files in Anki, for books with no cards in Anki. Largest book first. */
        public final Map<String, List<String>> unusedImagesByBook;
        public final int keptImages;
        public final int keptBooks;

        Plan(Map<String, List<String>> unusedImagesByBook, int keptImages, int keptBooks) {
            this.unusedImagesByBook = unusedImagesByBook;
            this.keptImages = keptImages;
            this.keptBooks = keptBooks;
        }

        public List<String> filesToDelete() {
            List<String> ret = new ArrayList<>();
            unusedImagesByBook.values().forEach(ret::addAll);
            return ret;
        }

        public boolean isEmpty() {
            return unusedImagesByBook.isEmpty();
        }
    }

    /** Returns the book key of a DeCor image file name in Anki, or null if it isn't a DeCor image. */
    static String bookKeyOfImage(String fileName) {
        Matcher m = PAGE_IMAGE.matcher(fileName);
        if (m.matches())
            return lastChars(m.group(1), BOOK_KEY_LENGTH);
        m = QUESTION_IMAGE.matcher(fileName);
        if (m.matches())
            return m.group(1);
        return null;
    }

    /**
     * Book keys referenced by the given cardKey field values. Any long hex run counts, so a cardKey that
     * was edited in Anki (e.g. wrapped in HTML) still keeps its book's images.
     */
    static Set<String> bookKeysOfCardKeys(Collection<String> cardKeys) {
        Set<String> ret = new HashSet<>();
        for (String cardKey : cardKeys) {
            Matcher m = HASH_IN_CARD_KEY.matcher(cardKey);
            while (m.find())
                ret.add(lastChars(m.group().toLowerCase(Locale.ROOT), BOOK_KEY_LENGTH));
        }
        return ret;
    }

    /**
     * @param mediaFiles names of media files in Anki (non-DeCor files are ignored)
     * @param cardKeys   cardKey field values of every DeCor note in Anki
     */
    public static Plan plan(Collection<String> mediaFiles, Collection<String> cardKeys) {
        Set<String> usedBooks = bookKeysOfCardKeys(cardKeys);
        Map<String, List<String>> unused = new HashMap<>();
        Set<String> keptBooks = new HashSet<>();
        int keptImages = 0;
        for (String file : mediaFiles) {
            String book = bookKeyOfImage(file);
            if (book == null)
                continue;
            if (usedBooks.contains(book)) {
                keptImages++;
                keptBooks.add(book);
            } else {
                unused.computeIfAbsent(book, k -> new ArrayList<>()).add(file);
            }
        }

        Map<String, List<String>> sorted = new LinkedHashMap<>();
        unused.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, List<String>> e) -> -e.getValue().size())
                        .thenComparing(Map.Entry::getKey))
                .forEach(e -> {
                    Collections.sort(e.getValue());
                    sorted.put(e.getKey(), e.getValue());
                });
        return new Plan(sorted, keptImages, keptBooks.size());
    }

    /**
     * Human-readable names for books known locally: the PDF's file name for PDFs in the PDF folder,
     * otherwise the custom Anki deck name saved for that hash. Books not found locally are absent.
     */
    public static Map<String, String> localBookNames(File pdfFolder, File imageFolder) {
        Map<String, String> names = new HashMap<>();
        File[] deckNameFiles = imageFolder.listFiles((dir, name) -> name.endsWith(".deckname"));
        if (deckNameFiles != null) {
            for (File f : deckNameFiles) {
                String hash = f.getName().substring(0, f.getName().length() - ".deckname".length());
                try {
                    String deckName = Files.readString(f.toPath(), StandardCharsets.UTF_8).trim();
                    if (!deckName.isEmpty())
                        names.put(lastChars(hash, BOOK_KEY_LENGTH), "Anki deck \"" + deckName + "\"");
                } catch (IOException ignored) {
                }
            }
        }
        File[] pdfs = pdfFolder.listFiles((dir, name) -> name.endsWith(".pdf"));
        if (pdfs != null) {
            for (File pdf : pdfs) {
                try {
                    String hash = PdfManager.sha512Of(pdf);
                    String name = pdf.getName().substring(0, pdf.getName().length() - ".pdf".length());
                    names.put(lastChars(hash, BOOK_KEY_LENGTH), name + ".pdf");
                } catch (IOException ignored) {
                }
            }
        }
        return names;
    }

    private static String lastChars(String s, int n) {
        return s.length() <= n ? s : s.substring(s.length() - n);
    }
}
