package fso.decor;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;

public class ScrollBar extends JPanel {
    private static final int WIDTH = 20;
    private final Page page;

    public ScrollBar(Page page) {
        this.page = page;
        setVisible(true);
    }

    /** Matches the bar to the page's displayed height, which changes with the zoom. */
    void setBarHeight(int height) {
        Dimension size = new Dimension(WIDTH, height);
        setMinimumSize(size);
        setPreferredSize(size);
        setMaximumSize(size);
    }

    @Override
    public void paint(Graphics g) {
        int height = getHeight();
        Graphics2D graphic2d = (Graphics2D) g;
        graphic2d.setColor(Color.GRAY);
        graphic2d.fillRect(0, 0, WIDTH, height);
        ArrayList<Double> cardPositions = page.getBook().getDeck().renderScrollBar(page.getPageNumber());
        for (int i = 0; i < cardPositions.size(); i += 2) {
            graphic2d.setColor(Color.BLUE);
            graphic2d.fillRect(0, (int) (cardPositions.get(i) * height), WIDTH,
                    (int) ((cardPositions.get(i+1) - cardPositions.get(i)) * height));
        }
    }
}
