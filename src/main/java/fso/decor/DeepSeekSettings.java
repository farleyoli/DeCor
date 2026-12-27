package fso.decor;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;

class DeepSeekSettings {
    /** Asks for the API key and saves it. Returns whether there is a key to use afterwards. */
    static boolean askForApiKey(Component parent) {
        JPasswordField field = new JPasswordField(GlobalConfig.getDeepSeekApiKey(), 36);
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(new JLabel("DeepSeek API key (from platform.deepseek.com):"), BorderLayout.NORTH);
        panel.add(field, BorderLayout.CENTER);
        if (confirm(parent, panel, field, "DeepSeek API key")) {
            try {
                GlobalConfig.setDeepSeekApiKey(new String(field.getPassword()));
            } catch (IOException e) {
                showSaveError(parent, e);
            }
        }
        return !GlobalConfig.getDeepSeekApiKey().isEmpty();
    }

    static void askForInstructions(Component parent, String pdfHash, String pdfName) {
        GlobalConfig config = GlobalConfig.getInstance(pdfHash);
        JTextArea area = new JTextArea(config.getDeepSeekInstructions(), 8, 45);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(new JLabel("Extra instructions for DeepSeek when it writes cards for \"" + pdfName + "\" (optional):"),
                BorderLayout.NORTH);
        panel.add(new JScrollPane(area), BorderLayout.CENTER);
        if (confirm(parent, panel, area, "DeepSeek instructions")) {
            try {
                config.setDeepSeekInstructions(area.getText());
            } catch (IOException e) {
                showSaveError(parent, e);
            }
        }
    }

    static void askForRules(Component parent) {
        JTextArea area = new JTextArea(GlobalConfig.getDeepSeekRules(), 26, 80);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setCaretPosition(0);
        JButton reset = new JButton("Back to default");
        reset.addActionListener(e -> {
            area.setText(DeepSeekClient.DEFAULT_RULES);
            area.setCaretPosition(0);
        });
        JPanel south = new JPanel(new BorderLayout(8, 0));
        south.add(reset, BorderLayout.WEST);
        south.add(new JLabel("Nothing is saved until you press OK."), BorderLayout.CENTER);
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(new JLabel("How DeepSeek should write cards (all PDFs):"), BorderLayout.NORTH);
        panel.add(new JScrollPane(area), BorderLayout.CENTER);
        panel.add(south, BorderLayout.SOUTH);
        if (confirm(parent, panel, area, "DeepSeek general instructions")) {
            try {
                GlobalConfig.setDeepSeekRules(area.getText());
            } catch (IOException e) {
                showSaveError(parent, e);
            }
        }
    }

    static void askForContextPages(Component parent) {
        int max = GlobalConfig.MAX_DEEPSEEK_CONTEXT_PAGES;
        JSpinner before = new JSpinner(new SpinnerNumberModel(GlobalConfig.getDeepSeekPagesBefore(), 0, max, 1));
        JSpinner after = new JSpinner(new SpinnerNumberModel(GlobalConfig.getDeepSeekPagesAfter(), 0, max, 1));
        JPanel spinners = new JPanel(new GridLayout(2, 2, 8, 6));
        spinners.add(new JLabel("Pages before:"));
        spinners.add(before);
        spinners.add(new JLabel("Pages after:"));
        spinners.add(after);
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.add(new JLabel("Whole pages sent to DeepSeek around the page of the marked region (all PDFs):"),
                BorderLayout.NORTH);
        panel.add(spinners, BorderLayout.WEST);
        if (confirm(parent, panel, before, "DeepSeek context pages")) {
            try {
                GlobalConfig.setDeepSeekContextPages((Integer) before.getValue(), (Integer) after.getValue());
            } catch (IOException e) {
                showSaveError(parent, e);
            }
        }
    }

    private static boolean confirm(Component parent, JPanel panel, JComponent focused, String title) {
        JOptionPane pane = new JOptionPane(panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION) {
            @Override
            public void selectInitialValue() {
                focused.requestFocusInWindow();
            }
        };
        JDialog dialog = pane.createDialog(parent, title);
        dialog.setVisible(true);
        dialog.dispose();
        return Integer.valueOf(JOptionPane.OK_OPTION).equals(pane.getValue());
    }

    private static void showSaveError(Component parent, IOException e) {
        JOptionPane.showMessageDialog(parent, "Could not save: " + e.getMessage(), "DeepSeek", JOptionPane.ERROR_MESSAGE);
    }
}
