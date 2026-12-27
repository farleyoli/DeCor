package fso.decor;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;

public class PageMouseListener implements MouseListener {
    private final Page page;
    private final Deck deck;

    private BookState state;
    public PageMouseListener(Page page, Deck deck) {
        this.page = page;
        this.deck = deck;
    }

    public PageMouseListener(Page page, Deck deck, BookState state) {
        this(page, deck);
        this.state = state;
    }


    @Override
    public void mouseClicked(MouseEvent e) {
        if (SwingUtilities.isRightMouseButton(e)) {
            handleRightClick(e);
            return;
        }
        if (e.isControlDown()) {
            mouseClickedWithControlDown(e);
            return;
        }
        if (state.getState() == State.WAIT_IMAGE_END) {
            // Ignore left-clicks during image selection
            return;
        }
        mouseClickedWithoutAdditionalKeys(e);
    }

    private void handleRightClick(MouseEvent e) {
        switch (state.getState()) {
            case READY -> {
                // Stored in page-image pixels, so the selection stays right if the zoom changes in between.
                Point start = page.toImagePoint(e.getPoint());
                state.startImageSelection(start.x, start.y, page.getPageNumber());
                page.repaintLabel();
            }
            case WAIT_IMAGE_END -> {
                int startPageNum = state.getImageStartPage();
                int endPageNum = page.getPageNumber();

                // Limit to same page or adjacent pages
                if (Math.abs(endPageNum - startPageNum) > 1) {
                    state.cancelImageSelection();
                    Page startPage = page.getBook().getPageById(startPageNum);
                    if (startPage != null) startPage.repaintLabel();
                    return;
                }

                state.finishImageSelection();

                try {
                    Point end = page.toImagePoint(e.getPoint());
                    File imageFile = cropAndSaveImage(end.x, end.y, endPageNum);
                    if (imageFile != null) {
                        state.setImageQuestionFile(imageFile);
                    }
                } catch (IOException ex) {
                    ex.printStackTrace();
                }

                // Repaint start page to clear crosshair
                Page startPage = page.getBook().getPageById(startPageNum);
                if (startPage != null) startPage.repaintLabel();
                if (endPageNum != startPageNum) {
                    page.repaintLabel();
                }
            }
            case WAIT_CARD_END -> {
                // Ignore right-clicks during card region selection
            }
        }
    }

    // All coordinates are in page-image pixels (see Page.toImagePoint).
    private File cropAndSaveImage(int endX, int endY, int endPageNum) throws IOException {
        int startX = state.getImageStartX();
        int startY = state.getImageStartY();
        int startPageNum = state.getImageStartPage();

        // Normalize page order
        if (endPageNum < startPageNum) {
            int tmp = startPageNum; startPageNum = endPageNum; endPageNum = tmp;
            int tmpX = startX; startX = endX; endX = tmpX;
            int tmpY = startY; startY = endY; endY = tmpY;
        }

        int left = Math.min(startX, endX);
        int right = Math.max(startX, endX);
        int width = right - left;

        if (width < 10) return null; // Too small, treat as cancel

        PdfManager pdfManager = page.getBook().getPdfManager();
        String hash = pdfManager.getPdfHash();

        if (startPageNum == endPageNum) {
            // Single page crop
            int top = Math.min(startY, endY);
            int bottom = Math.max(startY, endY);
            int height = bottom - top;
            if (height < 10) return null;

            File pageFile = pdfManager.getPage(startPageNum - 1);
            BufferedImage pageImg = ImageIO.read(pageFile);

            // Clamp to image bounds
            left = Math.max(0, left);
            top = Math.max(0, top);
            right = Math.min(pageImg.getWidth(), right);
            bottom = Math.min(pageImg.getHeight(), bottom);
            width = right - left;
            height = bottom - top;
            if (width < 10 || height < 10) return null;

            BufferedImage cropped = pageImg.getSubimage(left, top, width, height);

            String filename = hash + "_q_" + System.currentTimeMillis() + ".jpg";
            File outputFile = new File(GlobalConfig.getImageFolder(), filename);
            ImageIO.write(cropped, "jpg", outputFile);
            return outputFile;
        } else {
            // Cross-page crop (adjacent pages)
            File pageFile1 = pdfManager.getPage(startPageNum - 1);
            File pageFile2 = pdfManager.getPage(endPageNum - 1);
            BufferedImage img1 = ImageIO.read(pageFile1);
            BufferedImage img2 = ImageIO.read(pageFile2);

            // Clamp horizontal bounds
            left = Math.max(0, left);
            right = Math.min(Math.min(img1.getWidth(), img2.getWidth()), right);
            width = right - left;
            if (width < 10) return null;

            int cropTop1 = Math.max(0, startY);
            int cropBottom1 = img1.getHeight();
            int cropTop2 = 0;
            int cropBottom2 = Math.min(img2.getHeight(), endY);

            int h1 = cropBottom1 - cropTop1;
            int h2 = cropBottom2 - cropTop2;
            if (h1 + h2 < 10) return null;

            BufferedImage cropped1 = img1.getSubimage(left, cropTop1, width, h1);
            BufferedImage cropped2 = img2.getSubimage(left, cropTop2, width, h2);

            // Stitch vertically
            BufferedImage stitched = new BufferedImage(width, h1 + h2, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = stitched.createGraphics();
            g.drawImage(cropped1, 0, 0, null);
            g.drawImage(cropped2, 0, h1, null);
            g.dispose();

            String filename = hash + "_q_" + System.currentTimeMillis() + ".jpg";
            File outputFile = new File(GlobalConfig.getImageFolder(), filename);
            ImageIO.write(stitched, "jpg", outputFile);
            return outputFile;
        }
    }

    private void mouseClickedWithControlDown(MouseEvent e) {
        int pageNumber = page.getPageNumber();
        double position = getPercentagePosition(e);
        HashSet<Card> cards = (HashSet<Card>) deck.getCardsInPosition(pageNumber, position);
        if (!cards.isEmpty()) {
            new DeleteCardDialog(deck, cards, page.getBook());
        }
    }

    private void mouseClickedWithoutAdditionalKeys(MouseEvent e) {
        switch (state.getState()) {
            case READY -> {
                state.setCardStart(getPercentagePosition(e), page.getPageNumber());
                state.setStartedWithShift(e.isShiftDown());
            }
            case WAIT_CARD_END -> {
                int startPage = state.getPage();
                double start = state.setCardEnd();
                File questionImage = state.hasImageQuestion() ? state.getImageQuestionFile() : null;
                CardRegion region = new CardRegion(page.getBook(), startPage, start,
                        page.getPageNumber(), getPercentagePosition(e), questionImage);
                // Shift on either click means the user writes this card.
                boolean autoStart = GlobalConfig.isDeepSeekAutoStart() && !e.isShiftDown()
                        && !state.isStartedWithShift();
                // If the dialog is canceled, the image question stays pending.
                if (CardCreator.askForCards(region, List.of(), autoStart) && questionImage != null)
                    state.clearImageQuestion();
            }
            default -> throw new IllegalStateException("Unexpected value: " + state.getState());
        }
    }

    private double getPercentagePosition(MouseEvent e) {
        int pagePosition = e.getY();
        return (double) pagePosition / page.getPageHeight();
    }

    @Override
    public void mousePressed(MouseEvent e) {

    }

    @Override
    public void mouseReleased(MouseEvent e) {

    }

    @Override
    public void mouseEntered(MouseEvent e) {

    }

    @Override
    public void mouseExited(MouseEvent e) {

    }
}
