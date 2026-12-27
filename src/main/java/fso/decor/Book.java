package fso.decor;

import javax.swing.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

public class Book extends JPanel {
    private int lastPage;
    private final Deck deck;
    private final BookState state;
    private final HashMap<Integer, Page> idToPage;
    private PdfManager pdfManager;
    private double zoom = 1.0;
    private final DelegatedCards delegatedCards = new DelegatedCards(CardCreator::createCards);

    public Book(String pdfHash) {
        deck = new Deck(pdfHash);
        lastPage = 1;
        state = new BookState();
        idToPage = new HashMap<>();
    }

    public PdfManager getPdfManager() {
        return pdfManager;
    }

    public int getLastPage() {
        return lastPage;
    }

    // Page images are loaded by MainContainer for the pages near the visible area.
    public void addBlankPage(PdfManager pdfManager) {
        this.pdfManager = pdfManager;
        Page page = new Page(lastPage, this);
        idToPage.put(lastPage, page);
        lastPage++;
        add(page);
    }

    public double getZoom() {
        return zoom;
    }

    /** Resizes every page to the given zoom (1.0 = page images at their rendered size). EDT only. */
    public void setZoom(double zoom) {
        this.zoom = zoom;
        for (Page page : getPages())
            page.setZoom(zoom);
        revalidate();
        repaint();
    }

    /** All pages, in order. */
    public List<Page> getPages() {
        List<Page> pages = new ArrayList<>();
        for (int id = 1; id < lastPage; id++)
            pages.add(idToPage.get(id));
        return pages;
    }

    /** The page whose vertical extent contains y (in this component's coordinates), or null. */
    public Page getPageAt(int y) {
        for (Page page : getPages()) {
            if (y >= page.getY() && y < page.getY() + page.getHeight())
                return page;
        }
        return null;
    }

    public Deck getDeck() {
        return deck;
    }

    DelegatedCards getDelegatedCards() {
        return delegatedCards;
    }

    public BookState getState() {
        return state;
    }

    public Page getPageById(int id) {
        return idToPage.get(id);
    }

    public Page getLastMarkedPage() {
        if (deck.getPageToCards().size() > 0) {
            int lastMarkedPage = Collections.max(deck.getPageToCards().keySet());
            return idToPage.get(lastMarkedPage);
        }
        return null;
    }

    public Set<Integer> getIdsToAdd() {
        Set<Integer> ret = new HashSet<Integer>();
        for (int id : deck.getPageToCards().keySet()) {
            for (int i = id - 5; i <= id + 5; i++) {
                if (i < 0)
                    continue;
                ret.add(i);
            }
        }
        return ret;
    }

    public Set<Integer> getIdsSet() {
        return idToPage.keySet();
    }
}
