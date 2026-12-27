package fso.decor;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageTree;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.tools.imageio.ImageIOUtil;

import java.awt.image.BufferedImage;
import java.io.*;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import javax.swing.JProgressBar;

public class PdfManager {
    final private File source;
    final private File destFolder;
    final private PDDocument pdfDocument;
    final private PDFRenderer renderer;
    final private PDPageTree pageTree;
    private String hash;

    public PdfManager(File source, File destFolder) {
        this.source = source;
        this.destFolder = destFolder;

        try {
            pdfDocument = PDDocument.load(source);
        } catch (IOException e) {
            e.printStackTrace();
            throw new RuntimeException(e);
        }

        getPdfHash();

        pageTree = pdfDocument.getPages(); // .get(10).getBBox()
        renderer = new PDFRenderer(pdfDocument);
    }

    // PDFBox is not thread-safe: a PDDocument and its PDFRenderer must never be used by two threads at once.
    // Pages are rendered from background threads (one per page scrolled into view), so every method that
    // touches pdfDocument/pageTree/renderer is synchronized. Concurrent rendering corrupts PDFBox's shared
    // font state and produces garbled, mispositioned glyphs that then get cached on disk.
    public synchronized Pair<Integer, Integer> getWidthAndHeight(int pageNumber) {
        double dpi = (double) GlobalConfig.getDpi();
        int dpiRatio = 72;
        var boundingBox = pageTree.get(pageNumber).getBBox();
        return new Pair<Integer,Integer>((int) (boundingBox.getWidth() * (dpi / dpiRatio)), (int) (boundingBox.getHeight() * (dpi/dpiRatio)));
    }

    public File getPage(int page) {
        if (page < 0 || page > getNumberOfPages())
            return null;
        try {
            return convertPdfPageToJpg(page);
        } catch (IOException e) {
            e.printStackTrace();
            return null;
        }
    }

    public int getNumberOfPages() {
        return pdfDocument.getNumberOfPages();
    }

    public PdfManager(File source, File destFolder, boolean convertImmediately, JProgressBar bar) {
        this(source, destFolder);
        if (!convertImmediately)
            return;
        try {
            this.convertPdfToJpg(bar);
        } catch (IOException e) {
            e.printStackTrace();
            throw new RuntimeException(e);
        }
    }

    public void convertPdfToJpg(JProgressBar bar) throws IOException {
        int numberOfPages = pdfDocument.getNumberOfPages();
        for (int x = 0; x < numberOfPages; x++) {
            bar.setValue(100 * x / numberOfPages);
            convertPdfPageToJpg(x);
        }
    }

    public synchronized File convertPdfPageToJpg(int pageNumber) throws IOException {
        int dpi = GlobalConfig.getDpi();
        String formatted = String.format(destFolder.getAbsolutePath() + "/" + hash + "_" + "%07d" + ".%s", pageNumber, "jpg");
        File page = new File(formatted);
        if (!page.exists()) {
            BufferedImage bImage = renderer.renderImageWithDPI(pageNumber, dpi, ImageType.RGB);
            // Write to a temporary file and move it into place, so an interrupted write never leaves a
            // truncated image in the cache (the cache is never regenerated once the file exists).
            File tmp = new File(destFolder, String.format("%s_%07d.tmp", hash, pageNumber));
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp))) {
                if (!ImageIOUtil.writeImage(bImage, "jpg", out, dpi))
                    throw new IOException("No JPEG writer available to save page " + pageNumber);
            }
            Files.move(tmp.toPath(), page.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        return page;
    }

    /** Text of the given pages (counted from 1, inclusive); empty for scanned pages without a text layer. */
    public synchronized String getText(int firstPage, int lastPage) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setStartPage(firstPage);
        stripper.setEndPage(lastPage);
        return stripper.getText(pdfDocument);
    }

    public File getImageFile(int pageNumber) {
        // get page without actually making it
        String formatted = String.format(destFolder.getAbsolutePath() + "/" + hash + "_" + "%07d" + ".%s", pageNumber, "jpg");
        return new File(formatted);
    }

    public String getPdfHash() {
        if (hash != null)
            return hash;
        String algorithm = "SHA-512";
        try {
            hash = hashFile(algorithm, source);
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
        return hash;
    }

    /** SHA-512 of a file as lowercase hex, the same hash DeCor uses to identify PDFs. */
    public static String sha512Of(File f) throws IOException {
        try {
            return hashFile("SHA-512", f);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hashFile(String algorithm, File f) throws IOException, NoSuchAlgorithmException {
        // https://stackoverflow.com/questions/304268/getting-a-files-md5-checksum-in-java
        MessageDigest md = MessageDigest.getInstance(algorithm);

        try(BufferedInputStream in = new BufferedInputStream((new FileInputStream(f)));
            DigestOutputStream out = new DigestOutputStream(OutputStream.nullOutputStream(), md)) {
            in.transferTo(out);
        }

        String fx = "%0" + (md.getDigestLength()*2) + "x";
        return String.format(fx, new BigInteger(1, md.digest()));
    }
}
