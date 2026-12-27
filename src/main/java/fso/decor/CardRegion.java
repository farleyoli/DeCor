package fso.decor;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** The part of a book a card is about, plus the image cut out for its front, if any. Pages are counted from 1. */
class CardRegion {
    // A longer region is cut off for DeepSeek (not for the card).
    private static final int MAX_IMAGES = 8;
    private static final int MAX_PAGE_TEXT = 12000;
    private static final int MAX_EXAMPLES = 40;
    private static final int MIN_CROP_HEIGHT = 40;

    final Book book;
    final int startPage;
    final double start;
    final int endPage;
    final double end;
    final File questionImage;

    /** The two ends may be given in any order. */
    CardRegion(Book book, int startPage, double start, int endPage, double end, File questionImage) {
        boolean swap = endPage < startPage || endPage == startPage && end < start;
        this.book = book;
        this.startPage = swap ? endPage : startPage;
        this.start = swap ? end : start;
        this.endPage = swap ? startPage : endPage;
        this.end = swap ? start : end;
        this.questionImage = questionImage;
    }

    String describePages() {
        return startPage == endPage ? "page " + startPage : "pages " + startPage + "-" + endPage;
    }

    /** Starts asking DeepSeek for the cards of this region. EDT only. */
    DeepSeekJob askDeepSeek(List<Pair<String, String>> drafts) {
        String apiKey = GlobalConfig.getDeepSeekApiKey();
        List<String> localFronts = new ArrayList<>();
        book.getDeck().getCards().stream()
                .sorted((a, b) -> Integer.compare(b.getId(), a.getId()))
                .forEach(card -> localFronts.add(card.getFront()));
        return new DeepSeekJob(drafts, () -> new DeepSeekClient().writeCards(apiKey, buildRequest(drafts, localFronts)));
    }

    DeepSeekClient.Request buildRequest(List<Pair<String, String>> drafts, List<String> localFronts)
            throws IOException {
        PdfManager pdfManager = book.getPdfManager();
        GlobalConfig config = GlobalConfig.getInstance(pdfManager.getPdfHash());

        DeepSeekClient.Request request = new DeepSeekClient.Request();
        request.drafts = drafts;
        request.rules = GlobalConfig.getDeepSeekRules();
        request.instructions = config.getDeepSeekInstructions();

        int lastPage = Math.min(endPage, startPage + MAX_IMAGES - 1);
        for (int page = startPage; page <= lastPage; page++) {
            File file = pdfManager.getPage(page - 1);
            if (file == null)
                throw new IOException("Could not render page " + page);
            request.regionImages.add(crop(ImageIO.read(file), page == startPage ? start : 0, page == endPage ? end : 1));
        }
        int firstContextPage = Math.max(1, startPage - GlobalConfig.getDeepSeekPagesBefore());
        int lastContextPage = Math.min(pdfManager.getNumberOfPages(), lastPage + GlobalConfig.getDeepSeekPagesAfter());
        for (int page = firstContextPage; page <= lastContextPage; page++) {
            File file = pdfManager.getPage(page - 1);
            if (file == null)
                throw new IOException("Could not render page " + page);
            request.contextPages.add(Files.readAllBytes(file.toPath()));
        }
        if (questionImage != null)
            request.questionImage = Files.readAllBytes(questionImage.toPath());

        String text = pdfManager.getText(startPage, lastPage);
        request.pageText = text.length() > MAX_PAGE_TEXT ? text.substring(0, MAX_PAGE_TEXT) : text;

        List<String> fronts;
        try {
            fronts = AnkiConnectHandler.getInstance(pdfManager.getPdfHash())
                    .getRecentFronts(config.getDeckName(), GlobalConfig.getModelName(), 5 * MAX_EXAMPLES);
        } catch (IOException e) {
            fronts = List.of();  // Anki isn't running
        }
        request.exampleFronts = pickExamples(fronts.isEmpty() ? localFronts : fronts);
        return request;
    }

    static List<String> pickExamples(List<String> fronts) {
        List<String> ret = new ArrayList<>();
        for (String front : fronts) {
            String clean = front.replace("<br>", " ").replace("&nbsp;", " ").strip();
            if (clean.matches("(?i)eg\\b.*"))
                continue;  // only the user writes these
            // Very short and image fronts say nothing about how to word a card
            if (clean.length() < 4 || clean.contains("<img") || clean.length() > 300 || ret.contains(clean))
                continue;
            ret.add(clean);
            if (ret.size() == MAX_EXAMPLES)
                break;
        }
        return ret;
    }

    static byte[] crop(BufferedImage page, double from, double to) throws IOException {
        int height = page.getHeight();
        int top = (int) Math.max(0, Math.min(height, from * height));
        int bottom = (int) Math.max(top, Math.min(height, Math.ceil(to * height)));
        if (bottom - top < MIN_CROP_HEIGHT) {
            int middle = (top + bottom) / 2;
            top = Math.max(0, middle - MIN_CROP_HEIGHT / 2);
            bottom = Math.min(height, top + MIN_CROP_HEIGHT);
            top = Math.max(0, bottom - MIN_CROP_HEIGHT);
        }
        BufferedImage cropped = new BufferedImage(page.getWidth(), bottom - top, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = cropped.createGraphics();
        g.drawImage(page, 0, -top, null);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(cropped, "jpg", out))
            throw new IOException("No JPEG writer available");
        return out.toByteArray();
    }
}
