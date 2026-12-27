package fso.decor;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

class CardCreationDialog {

    static class Result {
        final List<Pair<String, String>> cards;
        final DeepSeekJob pendingJob;  // not null if DeepSeek was still writing the cards when OK was pressed

        private Result(List<Pair<String, String>> cards, DeepSeekJob pendingJob) {
            this.cards = cards;
            this.pendingJob = pendingJob;
        }
    }

    /** Asks for the cards of a region, starting from the given drafts. Returns null if canceled. */
    static Result show(CardRegion region, List<Pair<String, String>> drafts, boolean autoStart) {
        Dimension screenSize = Toolkit.getDefaultToolkit().getScreenSize();
        int width = screenSize.width / 3;
        int height = screenSize.height / 3;
        if (region.questionImage != null)
            return show("Create Card (Image Question)", "Question text (optional):", "Answer:", region, drafts, autoStart, width, height);
        return show("Create Card", "Question:", "Extra:", region, drafts, autoStart, width, height);
    }

    private static Result show(String title, String frontLabel, String backLabel, CardRegion region,
                               List<Pair<String, String>> drafts, boolean autoStart, int width, int height) {
        File imageFile = region.questionImage;
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridwidth = GridBagConstraints.REMAINDER;
        gbc.insets = new Insets(4, 4, 4, 4);
        gbc.weightx = 1;

        int gridy = 0;

        if (imageFile != null) {
            try {
                BufferedImage img = ImageIO.read(imageFile);
                int previewWidth = Math.min(width - 20, img.getWidth());
                int previewHeight = (int) ((double) img.getHeight() / img.getWidth() * previewWidth);
                if (previewHeight > height / 2) {
                    previewHeight = height / 2;
                    previewWidth = (int) ((double) img.getWidth() / img.getHeight() * previewHeight);
                }
                Image scaled = img.getScaledInstance(previewWidth, previewHeight, Image.SCALE_SMOOTH);
                JLabel imageLabel = new JLabel(new ImageIcon(scaled));
                imageLabel.setBorder(BorderFactory.createLineBorder(Color.GRAY));
                gbc.gridx = 0; gbc.gridy = gridy++; gbc.weighty = 0;
                gbc.fill = GridBagConstraints.NONE;
                panel.add(imageLabel, gbc);
            } catch (IOException e) {
                JLabel errorLabel = new JLabel("(image preview unavailable)");
                gbc.gridx = 0; gbc.gridy = gridy++; gbc.weighty = 0;
                gbc.fill = GridBagConstraints.HORIZONTAL;
                panel.add(errorLabel, gbc);
            }
        }

        JPanel rowsPanel = new JPanel();
        rowsPanel.setLayout(new BoxLayout(rowsPanel, BoxLayout.Y_AXIS));
        JScrollPane rowsScroll = new JScrollPane(rowsPanel);
        rowsScroll.setPreferredSize(new Dimension(width, height));
        rowsScroll.setBorder(null);
        rowsScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);

        gbc.gridx = 0; gbc.gridy = gridy++; gbc.weighty = 1;
        gbc.fill = GridBagConstraints.BOTH;
        panel.add(rowsScroll, gbc);

        List<Row> rows = new ArrayList<>();
        Runnable addRow = () -> {
            if (!rows.isEmpty()) {
                rowsPanel.add(new JSeparator());
            }
            Row row = new Row(frontLabel, backLabel, width, height);
            rows.add(row);
            rowsPanel.add(row);
            rowsPanel.revalidate();
            rowsPanel.repaint();
            SwingUtilities.invokeLater(() -> {
                JScrollBar sb = rowsScroll.getVerticalScrollBar();
                sb.setValue(sb.getMaximum());
            });
        };
        addRow.run();
        fillRows(rows, addRow, drafts);

        JButton plusButton = new PlusButton();
        plusButton.addActionListener(e -> addRow.run());
        plusButton.setToolTipText("Add another card");
        gbc.gridx = 0; gbc.gridy = gridy++; gbc.weighty = 0;
        gbc.fill = GridBagConstraints.NONE;
        gbc.anchor = GridBagConstraints.CENTER;
        panel.add(plusButton, gbc);

        DeepSeekBar deepSeekBar = new DeepSeekBar(region, rows, addRow, plusButton);
        gbc.gridx = 0; gbc.gridy = gridy++;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        panel.add(deepSeekBar, gbc);

        JOptionPane pane = new JOptionPane(panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION) {
            // JOptionPane focuses its default button (OK) once the dialog first gains focus, which overrode any
            // earlier focus request; focus the first question box instead so typing can start right away.
            @Override
            public void selectInitialValue() {
                rows.get(0).frontField.requestFocusInWindow();
            }
        };

        deepSeekBar.attachTo(pane);
        if (autoStart && !GlobalConfig.getDeepSeekApiKey().isEmpty())
            deepSeekBar.toggle();

        float opacity = GlobalConfig.getDialogOpacity();
        JDialog dialog;
        if (opacity < 1.0f) {
            dialog = new JDialog((Frame) null, title, true);
            dialog.setUndecorated(true);
            dialog.setContentPane(pane);
            dialog.pack();
            dialog.setLocationRelativeTo(null);
            dialog.setOpacity(opacity);
            pane.addPropertyChangeListener(e -> {
                if (dialog.isVisible() && e.getPropertyName().equals(JOptionPane.VALUE_PROPERTY)) {
                    dialog.setVisible(false);
                }
            });
        } else {
            dialog = pane.createDialog(null, title);
        }

        if (opacity < 1.0f) {
            // The translucent dialog isn't built by JOptionPane, so nothing calls selectInitialValue() for it.
            dialog.addWindowFocusListener(new WindowAdapter() {
                private boolean focused = false;

                @Override
                public void windowGainedFocus(WindowEvent e) {
                    if (!focused) {
                        focused = true;
                        pane.selectInitialValue();
                    }
                }
            });
        }

        dialog.setVisible(true);

        Object selectedValue = pane.getValue();
        int result = (selectedValue == null ? JOptionPane.CLOSED_OPTION : (Integer) selectedValue);
        dialog.dispose();

        if (result != JOptionPane.OK_OPTION) {
            deepSeekBar.cancel();
            return null;
        }

        List<Pair<String, String>> results = new ArrayList<>();
        for (Row row : rows) {
            results.add(row.getResult());
        }
        return new Result(results, deepSeekBar.job);
    }

    private static void fillRows(List<Row> rows, Runnable addRow, List<Pair<String, String>> cards) {
        while (rows.size() < cards.size())
            addRow.run();
        for (int i = 0; i < cards.size(); i++) {
            rows.get(i).frontField.setText(cards.get(i).first);
            rows.get(i).backField.setText(cards.get(i).second);
        }
    }

    /**
     * The button that has DeepSeek fill in the rows. Until it answers, the rows can't be edited, but the dialog can
     * already be confirmed: the job is then handed to the caller, which creates the cards when it is done.
     */
    private static class DeepSeekBar extends JPanel {
        private static final String FILL = "Fill with DeepSeek";
        private static final String SHORTCUT = "control D";

        private final CardRegion region;
        private final List<Row> rows;
        private final Runnable addRow;
        private final JButton plusButton;
        private final JButton button = new JButton(FILL);
        private final JLabel status = new JLabel(" ");
        private JOptionPane pane;
        DeepSeekJob job;  // null unless DeepSeek is writing

        DeepSeekBar(CardRegion region, List<Row> rows, Runnable addRow, JButton plusButton) {
            super(new BorderLayout(8, 0));
            this.region = region;
            this.rows = rows;
            this.addRow = addRow;
            this.plusButton = plusButton;
            button.setToolTipText("Ctrl+D. Anything already typed is used as a draft.");
            button.addActionListener(e -> toggle());
            add(button, BorderLayout.WEST);
            add(status, BorderLayout.CENTER);
        }

        void attachTo(JOptionPane pane) {
            this.pane = pane;
            pane.getInputMap(WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(SHORTCUT), "deepseek");
            pane.getActionMap().put("deepseek", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    if (job == null)
                        toggle();
                }
            });
        }

        private void toggle() {
            if (job != null) {
                cancel();
                finish(" ", false);
                return;
            }
            if (GlobalConfig.getDeepSeekApiKey().isEmpty() && !DeepSeekSettings.askForApiKey(this))
                return;

            // Blank rows are dropped, so that the answers line up with the rows they were drafted in.
            List<Pair<String, String>> drafts = new ArrayList<>();
            for (Row row : rows) {
                Pair<String, String> draft = row.getResult();
                if (!draft.first.isBlank() || !draft.second.isBlank())
                    drafts.add(draft);
            }
            for (Row row : rows)
                row.clear();
            fillRows(rows, addRow, drafts);

            setEditable(false);
            button.setText("Stop");
            showStatus("Writing... press OK to finish in the background", false);
            job = region.askDeepSeek(drafts);
            job.setHandlers(cards -> {
                if (isConfirmed())
                    return false;  // the caller takes over
                fillRows(rows, addRow, cards);
                finish("Done. Edit if needed, then press OK", false);
                return true;
            }, error -> {
                if (isConfirmed())
                    return false;
                finish(error, true);
                return true;
            });
            rows.get(0).frontField.requestFocusInWindow();
        }

        private boolean isConfirmed() {
            return Integer.valueOf(JOptionPane.OK_OPTION).equals(pane.getValue());
        }

        void cancel() {
            if (job != null)
                job.cancel();
            job = null;
        }

        private void finish(String message, boolean isError) {
            job = null;
            button.setText(FILL);
            setEditable(true);
            showStatus(message, isError);
            rows.get(0).frontField.requestFocusInWindow();
        }

        private void showStatus(String message, boolean isError) {
            status.setText(message);
            status.setToolTipText(isError ? message : null);
            status.setForeground(isError ? Color.RED : Color.GRAY);
        }

        private void setEditable(boolean editable) {
            plusButton.setEnabled(editable);
            for (Row row : rows) {
                row.frontField.setEditable(editable);
                row.backField.setEditable(editable);
            }
        }
    }

    private static class Row extends JPanel {
        final QuestionTextField frontField;
        final QuestionTextField backField;

        Row(String frontLabel, String backLabel, int width, int height) {
            super(new GridBagLayout());
            frontField = new QuestionTextField(width, height);
            backField = new QuestionTextField(width, height);

            JScrollPane frontScroll = new JScrollPane(frontField);
            JScrollPane backScroll = new JScrollPane(backField);
            frontScroll.setPreferredSize(new Dimension(width, height / 6));
            backScroll.setPreferredSize(new Dimension(width, height / 12));

            GridBagConstraints gbc = new GridBagConstraints();
            gbc.gridwidth = GridBagConstraints.REMAINDER;
            gbc.fill = GridBagConstraints.HORIZONTAL;
            gbc.insets = new Insets(4, 4, 4, 4);
            gbc.weightx = 1;

            gbc.gridx = 0; gbc.gridy = 0; gbc.weighty = 0;
            add(new JLabel(frontLabel), gbc);

            gbc.gridy = 1; gbc.weighty = 0.5;
            gbc.fill = GridBagConstraints.BOTH;
            add(frontScroll, gbc);

            gbc.gridy = 2; gbc.weighty = 0;
            gbc.fill = GridBagConstraints.HORIZONTAL;
            add(new JLabel(backLabel), gbc);

            gbc.gridy = 3; gbc.weighty = 0.5;
            gbc.fill = GridBagConstraints.BOTH;
            add(backScroll, gbc);
        }

        void clear() {
            frontField.setText("");
            backField.setText("");
        }

        Pair<String, String> getResult() {
            return new Pair<>(frontField.getText(), backField.getText());
        }
    }

    private static class PlusButton extends JButton {
        PlusButton() {
            super("+");
            setContentAreaFilled(false);
            setFocusPainted(false);
            setBorderPainted(false);
            setFont(new Font("SansSerif", Font.BOLD, 20));
            setForeground(Color.WHITE);
            setBackground(new Color(60, 120, 220));
            setPreferredSize(new Dimension(36, 36));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (getModel().isPressed()) {
                g2.setColor(getBackground().darker());
            } else if (getModel().isRollover()) {
                g2.setColor(getBackground().brighter());
            } else {
                g2.setColor(getBackground());
            }
            g2.fillOval(0, 0, getWidth(), getHeight());
            super.paintComponent(g);
        }
    }
}
