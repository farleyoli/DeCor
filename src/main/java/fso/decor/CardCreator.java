package fso.decor;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Turns what was entered for a region, by the user or by DeepSeek, into cards of the book and of Anki. EDT only. */
class CardCreator {
    /**
     * Shows the card dialog and creates the cards entered, or leaves them to DeepSeek if it hasn't finished yet.
     * With autoStart, DeepSeek starts writing right away if there is an API key.
     * Returns false if nothing came of it (dialog canceled, or confirmed without any text).
     */
    static boolean askForCards(CardRegion region, List<Pair<String, String>> drafts, boolean autoStart) {
        CardCreationDialog.Result result = CardCreationDialog.show(region, drafts, autoStart);
        if (result == null)
            return false;
        if (result.pendingJob != null) {
            region.book.getDelegatedCards().add(region, result.pendingJob);
            return true;
        }
        return createCards(region, result.cards);
    }

    /** Returns false if every card was empty. */
    static boolean createCards(CardRegion region, List<Pair<String, String>> cards) {
        Book book = region.book;
        String imageTag = region.questionImage == null ? null
                : "<img src=\"" + shortName(region.questionImage) + "\">";

        List<Card> newCards = new ArrayList<>();
        for (Pair<String, String> card : cards) {
            String front = card.first == null ? "" : card.first.strip();
            String back = card.second == null ? "" : card.second.strip();
            if (front.isEmpty() && (imageTag == null || back.isEmpty()))
                continue;
            if (imageTag != null)
                front = front.isEmpty() ? imageTag : front + "<br>" + imageTag;
            newCards.add(book.getDeck().addCard(front, back, region.startPage, region.start, region.endPage, region.end));
        }
        if (newCards.isEmpty())
            return false;

        for (int id = region.startPage; id <= region.endPage; id++)
            book.getPageById(id).repaintScrollBar();
        saveDeck(book);
        syncCards(newCards, book, region.questionImage);
        return true;
    }

    // Anki can't handle the whole name
    private static String shortName(File file) {
        String name = file.getName();
        return name.length() > 50 ? name.substring(name.length() - 50) : name;
    }

    private static void syncCards(List<Card> cards, Book book, File questionImage) {
        String hash = book.getPdfManager().getPdfHash();
        Set<Integer> pagesToTransfer = book.getIdsToAdd();
        new Thread(() -> {
            AnkiConnectHandler handler = AnkiConnectHandler.getInstance(hash);
            if (!handler.isConnected())
                return;

            String modelName = GlobalConfig.getModelName();
            GlobalConfig config = GlobalConfig.getInstance(hash);
            handler.createModelIfAbsent(modelName);
            handler.createDeckIfAbsent(config.getDeckName());
            handler.transferMedia(pagesToTransfer);
            if (questionImage != null)
                handler.transferSingleFile(questionImage);
            for (Card card : cards) {
                handler.addCard(card.getAnkiRequest(modelName));
                card.setNew(false);
            }
        }).start();
    }

    private static void saveDeck(Book book) {
        File fileToSave = new File(GlobalConfig.getImageFolder(), book.getPdfManager().getPdfHash() + ".deck");
        try (PrintWriter out = new PrintWriter(fileToSave)) {
            out.print(book.getDeck().getSerialiseString());
        } catch (IOException ex) {
            throw new RuntimeException(ex);
        }
    }
}
