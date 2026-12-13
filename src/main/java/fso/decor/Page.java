package fso.decor;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Page extends JPanel {
    // Page images are loaded off the EDT. PdfManager renders one page at a time anyway; a second thread lets
    // already-rendered pages load from disk while another page is being rendered.
    private static final ExecutorService IMAGE_LOADER = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "page-image-loader");
        t.setDaemon(true);
        return t;
    });

    private final PageCanvas canvas;
    private final ScrollBar bar;
    private final int pageNumber;
    private final Book book;

    // Size of the page image at 100% zoom: estimated from the PDF until the rendered image has been loaded.
    private int baseWidth;
    private int baseHeight;
    private double zoom;

    // Only accessed on the EDT.
    private BufferedImage image;   // null while the page is blank
    private boolean loading;

    public Page(int pageNumber, Book book) {
        this.book = book;
        this.pageNumber = pageNumber;
        this.zoom = book.getZoom();
        setLayout(new FlowLayout(FlowLayout.CENTER, 0, 0));

        var size = book.getPdfManager().getWidthAndHeight(pageNumber - 1);
        baseWidth = size.first;
        baseHeight = size.second;

        bar = new ScrollBar(this);
        canvas = new PageCanvas();
        add(bar);
        add(canvas);
        canvas.addMouseListener(new PageMouseListener(this, book.getDeck(), book.getState()));
        updateSize();
    }

    /** Starts loading the page image in the background, unless it is already shown or loading. EDT only. */
    public void showImage() {
        if (image != null || loading)
            return;
        loading = true;
        IMAGE_LOADER.submit(() -> {
            BufferedImage loaded = null;
            try {
                File file = book.getPdfManager().getPage(pageNumber - 1);
                if (file != null)
                    loaded = ImageIO.read(file);
            } catch (IOException | RuntimeException e) {
                e.printStackTrace();
            }
            BufferedImage result = loaded;
            SwingUtilities.invokeLater(() -> {
                loading = false;
                if (result == null)
                    return;
                image = result;
                if (result.getWidth() != baseWidth || result.getHeight() != baseHeight) {
                    baseWidth = result.getWidth();
                    baseHeight = result.getHeight();
                    updateSize();
                }
                canvas.repaint();
            });
        });
    }

    /** Frees the page image; the page keeps its size and is drawn blank. EDT only. */
    public void hideImage() {
        image = null;
        canvas.repaint();
    }

    public boolean isBlank() {
        return image == null;
    }

    /** EDT only. */
    void setZoom(double zoom) {
        this.zoom = zoom;
        updateSize();
    }

    private void updateSize() {
        int width = (int) Math.round(baseWidth * zoom);
        int height = (int) Math.round(baseHeight * zoom);
        canvas.setPreferredSize(new Dimension(width, height));
        bar.setBarHeight(height);
        revalidate();
    }

    /** Converts a point on the page as displayed to pixels of the page image (which is at 100% zoom). */
    public Point toImagePoint(Point displayed) {
        return new Point((int) Math.round(displayed.x / zoom), (int) Math.round(displayed.y / zoom));
    }

    /** Where the page image's top-left corner is, in the coordinates of the given ancestor component. */
    Point getImageLocationIn(Component ancestor) {
        return SwingUtilities.convertPoint(canvas, 0, 0, ancestor);
    }

    private void paintSelectionOverlay(Graphics2D g2d) {
        BookState bookState = book.getState();
        if (bookState.getState() == State.WAIT_IMAGE_END && bookState.getImageStartPage() == pageNumber) {
            // The start of the selection is stored in image pixels.
            int x = (int) Math.round(bookState.getImageStartX() * zoom);
            int y = (int) Math.round(bookState.getImageStartY() * zoom);

            // Draw crosshair at first click position
            g2d.setColor(new Color(0, 120, 215, 200));
            g2d.setStroke(new BasicStroke(2));
            g2d.drawLine(x - 20, y, x + 20, y);
            g2d.drawLine(x, y - 20, x, y + 20);
            g2d.drawOval(x - 10, y - 10, 20, 20);
        }
    }

    public int getPageNumber() {
        return pageNumber;
    }

    /** Height of the page as currently displayed (i.e. at the current zoom). */
    public int getPageHeight() {
        return canvas.getPreferredSize().height;
    }

    public void repaintScrollBar() {
        bar.repaint();
    }

    public void repaintLabel() {
        canvas.repaint();
    }

    public Book getBook() {
        return book;
    }

    /** Draws the page image scaled to the page's current size, or a gray placeholder while it isn't loaded. */
    private class PageCanvas extends JComponent {
        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2d = (Graphics2D) g.create();
            try {
                int width = getWidth();
                int height = getHeight();
                BufferedImage img = image;
                if (img == null) {
                    g2d.setColor(Color.LIGHT_GRAY);
                    g2d.fillRect(0, 0, width, height);
                } else {
                    if (width != img.getWidth() || height != img.getHeight())
                        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g2d.drawImage(img, 0, 0, width, height, null);
                }
                paintSelectionOverlay(g2d);
            } finally {
                g2d.dispose();
            }
        }
    }
}
