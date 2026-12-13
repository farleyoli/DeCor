package fso.decor;

import javax.swing.*;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import javax.swing.filechooser.FileNameExtensionFilter;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public class MainContainer extends JFrame {
    final private Book book;
    final private File destFolder;
    final private File source;
    final private JScrollPane scrollPane;
    final private PdfManager pdfManager;

    final private int scrollPaneMouseIncrement = 18;
    private String pdfName = "";
    private int maxPositionOfPage;
    private JLabel ankiStatusLabel;
    private JLabel sessionCardCountLabel;
    private JLabel imageQuestionLabel;

    public MainContainer() {
        this(null);
    }

    public MainContainer(String pdfNameParam) {  // null indicates we have to pick it
        setupMenuBar();

        createDirectories();

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        if (pdfNameParam == null)
            pdfName = fetchPdfName(false);
        else
            pdfName = pdfNameParam;

        source = getPdfFile();

        destFolder = GlobalConfig.getImageFolder();

        pdfManager = new PdfManager(source, destFolder);

        String hash = pdfManager.getPdfHash();
        GlobalConfig config = GlobalConfig.getInstance(hash);
        config.setPdfName(pdfName);

        book = new Book(hash);
        book.setLayout(new BoxLayout(book, BoxLayout.Y_AXIS));
        scrollPane = new JScrollPane(book);
        scrollPane.getVerticalScrollBar().setUnitIncrement(scrollPaneMouseIncrement);
        getContentPane().add(scrollPane);

        setupPanel();

        setKeybindings();

        // TODO: set this in the config
        setTitle("DeCor - " + pdfName);
        setSize(1366, 768);
        setVisible(true);
        addListenersForRendering();
        scrollToLastMarkedPage();
        getPageToPosition();

        updateAnkiStatus();
        Timer ankiTimer = new Timer(10000, e -> updateAnkiStatus());
        ankiTimer.start();

        Timer cardCountTimer = new Timer(1000, e -> {
            updateSessionCardCount();
            updateImageQuestionStatus();
        });
        cardCountTimer.start();
    }

    private File getPdfFile() {
        return getPdfFile(true);
    }

    private File getPdfFile(boolean showDialog) {
        File dest = new File(GlobalConfig.getPdfFolder(), pdfName + ".pdf");
        if (dest.exists())
            return dest;

        if (showDialog)
            JOptionPane.showMessageDialog(null, "Please select a PDF file.");
        // choose a pdf file from somewhere else
        JFileChooser fileChooser = new JFileChooser();
        FileNameExtensionFilter filter = new FileNameExtensionFilter("PDF Files", "pdf");
        fileChooser.setFileFilter(filter);

        int result = fileChooser.showOpenDialog(null);

        if (result == JFileChooser.APPROVE_OPTION) {
            String filepath = fileChooser.getSelectedFile().getAbsolutePath();
            File source = new File(filepath);
            pdfName = fileChooser.getSelectedFile().getName().replace(".pdf", "");
            dest = new File(GlobalConfig.getPdfFolder(), pdfName + ".pdf");
            try {
                Files.copy(source.toPath(), dest.toPath(),StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                e.printStackTrace();
                System.exit(1);
            }
            return dest;
        }

        System.err.println("No valid pdf file was provided for the program to work with");
        System.exit(1);

        return null;
    }

    private void createDirectories() {
        File linuxDirectory = GlobalConfig.getBaseFolder();
        if (!linuxDirectory.exists())
            linuxDirectory.mkdirs();
        File pdfDirectory = GlobalConfig.getPdfFolder();
        if (!pdfDirectory.exists()) {
            pdfDirectory.mkdirs();
        }
        File imageDirectory = GlobalConfig.getImageFolder();
        if (!imageDirectory.exists()) {
            imageDirectory.mkdirs();
        }
    }

    private void scrollToLastMarkedPage() {
        Page lastMarkedPage = book.getLastMarkedPage();
        if (lastMarkedPage == null) // We need this for when no page is marked
            return;
        JViewport view = scrollPane.getViewport();
        Point p = lastMarkedPage.getLocation();
        view.setViewPosition(p);
    }

    private Map<Integer, Integer> getPageToPosition() {
        Map<Integer, Integer> ret = new HashMap<>();
        int maxPositionOfPage = -1;
        for (int id : book.getIdsSet()) {
            int pageStep = GlobalConfig.getPageStep();
            int pos = (int) Math.round(book.getPageById(id).getLocation().getY() / pageStep) * pageStep;
            ret.put(pos, id);
            if (pos > maxPositionOfPage)
                maxPositionOfPage = pos;
        }
        this.maxPositionOfPage = maxPositionOfPage;
        return ret;
    }

    // TODO: verify if there isn't a better kind of event to use here
    private void addListenersForRendering() {
        int pageStep = GlobalConfig.getPageStep();
        int imageFileBufferSize = GlobalConfig.getImageFileBufferSize();
        Map<Integer, Integer> positions = getPageToPosition();
        JViewport view = scrollPane.getViewport();
        view.addChangeListener(new ChangeListener() {
            @Override
            public void stateChanged(ChangeEvent e) {
                int position = Math.round(view.getViewPosition().y / pageStep) * pageStep;

                // TODO: this looks okay now, but check that the multi-threading logic is working well better later

                // show pages
                for (int i = position - imageFileBufferSize * pageStep;
                     i <= maxPositionOfPage && i <= position + imageFileBufferSize * pageStep;
                     i += pageStep)
                {
                    if (positions.containsKey(i)) {
                        Page p = book.getPageById(positions.get(i));
                        // System.out.println("Before check");  // DEBUG
                        if (p != null && p.isBlank()) {
                            // if I don't spawn new threads, scrolling is blocked when these are running
                            new Thread(() -> {
                                // System.out.println("After check");  // DEBUG
                                p.showImage();
                            }).start();
                        }
                    }
                }
                
                // hide pages after
                for (int i = position + (imageFileBufferSize + 1) * pageStep;
                     i <= maxPositionOfPage && i <= position + (3 * imageFileBufferSize + 1) * pageStep;
                     i += pageStep)
                {
                    if (positions.containsKey(i)) {
                        Page p = book.getPageById(positions.get(i));
                        if (p != null && !p.isBlank()) {
                            p.hideImage();
                        }
                    }
                }

                // hide pages before
                for (int i = position - (imageFileBufferSize + 1) * pageStep;
                     i >= 0 && i >= position - (3 * imageFileBufferSize + 1) * pageStep;
                     i -= pageStep)
                {
                    if (positions.containsKey(i)) {
                        Page p = book.getPageById(positions.get(i));
                        if (p != null && !p.isBlank()) {
                            p.hideImage();
                        }
                    }
                }
            }
        });
    }

    private String fetchPdfName(boolean forceOpen) {
        if (forceOpen) {
            getPdfFile(false);
            return pdfName;
        }
        File pdfDir = GlobalConfig.getPdfFolder();
        ArrayList<String> choicesList = new ArrayList<>();
        for (final File fileEntry : pdfDir.listFiles()) {
            if (!fileEntry.isDirectory() && fileEntry.getName().endsWith(".pdf"))
                choicesList.add(fileEntry.getName().substring(0, fileEntry.getName().length() - 4));
        }
        if (choicesList.size() == 0) {
            getPdfFile();
            return pdfName;
        }
        String[] choices = new String[choicesList.size()];
        choicesList.toArray(choices);
        return (String) JOptionPane.showInputDialog(null, "Choose pdf to open",
                "Choose pdf to open", JOptionPane.QUESTION_MESSAGE, null,
                choices, // Array of choices
                choices[0]); // Initial choice
    }

    private void setupPanel() {
        int total = pdfManager.getNumberOfPages();
        for (int pageNumber = 0; pageNumber < total; pageNumber++) {
            book.addBlankPage(pdfManager);
        }
    }

    private void setKeybindings() {
        setActions();
        // All keys are window-wide rather than only while the scroll pane has focus: the window is built off the
        // EDT, and Java sometimes activates it without giving any component focus, which silently disabled them.
        InputMap im = scrollPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);

        // The look and feel's own scrolling keys (arrows, Page Up/Down, Ctrl+Home/End) normally only work while
        // focus is inside the scroll pane, so make them window-wide as well, plus plain Home/End.
        InputMap lafScrollKeys = scrollPane.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        KeyStroke[] lafStrokes = lafScrollKeys.allKeys();
        if (lafStrokes != null) {
            for (KeyStroke stroke : lafStrokes)
                im.put(stroke, lafScrollKeys.get(stroke));
        }
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_HOME, 0), "scrollHome");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_END, 0), "scrollEnd");

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_J, 0), "move unit down");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_K, 0), "move unit up");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_D, 0), "move down");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_U, 0), "move up");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, 0), "delete");
        im.put(KeyStroke.getKeyStroke("control S"), "save deck");
        im.put(KeyStroke.getKeyStroke("control A"), "sync anki");
    }

    private void setActions() {
        scrollPane.getActionMap().put("move unit down", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                JScrollBar bar = scrollPane.getVerticalScrollBar();
                bar.setValue(bar.getValue() + 50);
            }
        });

        scrollPane.getActionMap().put("move unit up", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                JScrollBar bar = scrollPane.getVerticalScrollBar();
                bar.setValue(bar.getValue() - 50);
            }
        });

        scrollPane.getActionMap().put("move down", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                JScrollBar bar = scrollPane.getVerticalScrollBar();
                bar.setValue(bar.getValue() + 200);
            }
        });

        scrollPane.getActionMap().put("move up", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                JScrollBar bar = scrollPane.getVerticalScrollBar();
                bar.setValue(bar.getValue() - 200);
            }
        });

        scrollPane.getActionMap().put("delete", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                book.remove(3);
                book.revalidate();
                book.repaint();
            }
        });
        scrollPane.getActionMap().put("save deck", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                saveDeck();
            }
        });
        scrollPane.getActionMap().put("sync anki", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                saveAndSyncAnki();
            }
        });
    }

    // TODO: don't throw here, show a dialog or something 
    private void saveDeck() {
        File fileToSave = new File(GlobalConfig.getImageFolder(), pdfManager.getPdfHash() + ".deck");
        try (PrintWriter out = new PrintWriter(fileToSave)) {
            out.print(book.getDeck().getSerialiseString());
            JOptionPane.showMessageDialog(null, "Saved file successfully!");
        } catch (IOException ex) {
            throw new RuntimeException(ex);
        }
    }

    private void changeAnkiDeckName() {
        String hash = pdfManager.getPdfHash();
        GlobalConfig config = GlobalConfig.getInstance(hash);
        String oldDeckName = config.getDeckName();

        String newDeckName = (String) JOptionPane.showInputDialog(this,
                "Anki deck name for \"" + pdfName + "\":",
                "Change Anki deck name", JOptionPane.PLAIN_MESSAGE,
                null, null, oldDeckName);
        if (newDeckName == null)
            return;

        newDeckName = newDeckName.replace("\r", "").replace("\n", "").trim();
        if (newDeckName.isEmpty()) {
            JOptionPane.showMessageDialog(this, "The deck name cannot be empty.",
                    "Invalid deck name", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (newDeckName.equals(oldDeckName))
            return;

        config.setDeckName(newDeckName);

        AnkiConnectHandler handler = AnkiConnectHandler.getInstance(hash);
        if (handler.isConnected() && handler.deckExists(oldDeckName)) {
            int rename = JOptionPane.showConfirmDialog(this,
                    "The Anki deck \"" + oldDeckName + "\" already exists.\n" +
                            "Rename it to \"" + newDeckName + "\" and move its existing cards?",
                    "Rename deck in Anki", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
            if (rename == JOptionPane.YES_OPTION && !handler.renameDeck(oldDeckName, newDeckName)) {
                JOptionPane.showMessageDialog(this,
                        "The new deck name was saved, but Anki could not rename the existing deck.",
                        "Rename failed", JOptionPane.WARNING_MESSAGE);
                return;
            }
        }

        JOptionPane.showMessageDialog(this,
                "Anki deck name saved: " + newDeckName,
                "Anki deck name", JOptionPane.INFORMATION_MESSAGE);
    }

    private void saveAndSyncAnki() {
        AnkiConnectHandler handler = AnkiConnectHandler.getInstance(pdfManager.getPdfHash());

        if (!handler.isConnected()) {
            JOptionPane.showMessageDialog(this,
                    "Cannot connect to Anki.\nMake sure Anki is running and the AnkiConnect plugin is installed.",
                    "Anki not connected", JOptionPane.ERROR_MESSAGE);
            return;
        }

        int dialogResult = JOptionPane.showConfirmDialog(null,
                "Would you like to Sync with Anki?");
        if (dialogResult != JOptionPane.YES_OPTION) {
            return;
        }

        File fileToSave = new File(GlobalConfig.getImageFolder(), pdfManager.getPdfHash() + ".deck");
        try (PrintWriter out = new PrintWriter(fileToSave)) {
            out.print(book.getDeck().getSerialiseString());
        } catch (IOException ex) {
            throw new RuntimeException(ex);
        }

        String modelName = GlobalConfig.getModelName();
        GlobalConfig config = GlobalConfig.getInstance(pdfManager.getPdfHash());
        handler.createModelIfAbsent(modelName);
        handler.createDeckIfAbsent(config.getDeckName());
        handler.transferMedia(book.getIdsToAdd());
        for (Card card : book.getDeck().getCards()) {
            if (!card.isNew())
                continue;

            card.setNew(false);
            handler.addCard(card.getAnkiRequest(modelName));
        }
        JOptionPane.showMessageDialog(null,
                "Synced with Anki and saved file successfully!");
    }

    private void updateSessionCardCount() {
        int count = book.getDeck().getSessionCardCount();
        sessionCardCountLabel.setText("Cards added: " + count);
    }

    private void updateImageQuestionStatus() {
        BookState bookState = book.getState();
        if (bookState.getState() == State.WAIT_IMAGE_END) {
            imageQuestionLabel.setText("Img Q: Selecting...");
            imageQuestionLabel.setForeground(new Color(200, 150, 0));
            imageQuestionLabel.setVisible(true);
        } else if (bookState.hasImageQuestion()) {
            imageQuestionLabel.setText("Img Q: Ready");
            imageQuestionLabel.setForeground(new Color(0, 128, 0));
            imageQuestionLabel.setVisible(true);
        } else {
            imageQuestionLabel.setVisible(false);
        }
    }

    private void updateAnkiStatus() {
        new Thread(() -> {
            boolean connected = AnkiConnectHandler.getInstance(pdfManager != null ?
                    pdfManager.getPdfHash() : "").isConnected();
            SwingUtilities.invokeLater(() -> {
                if (connected) {
                    ankiStatusLabel.setText("Anki: Connected");
                    ankiStatusLabel.setForeground(new Color(0, 128, 0));
                } else {
                    ankiStatusLabel.setText("Anki: Not connected");
                    ankiStatusLabel.setForeground(Color.RED);
                }
            });
        }).start();
    }

    private static final String CLEAN_ANKI_IMAGES_TITLE = "Clean unused images in Anki";

    // Removes DeCor images from Anki's media folder for books that have no cards left in Anki.
    // Reading Anki happens off the EDT; nothing is deleted unless both media and cards were read successfully.
    private void cleanUnusedAnkiImages() {
        AnkiConnectHandler handler = AnkiConnectHandler.getInstance(pdfManager.getPdfHash());
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        new Thread(() -> {
            AnkiMediaCleaner.Plan plan = null;
            Map<String, String> names = null;
            String error = null;
            if (!handler.isConnected()) {
                error = "Cannot connect to Anki.\nMake sure Anki is running and the AnkiConnect plugin is installed.";
            } else {
                try {
                    plan = AnkiMediaCleaner.plan(handler.getMediaFileNames("*.jpg"), handler.getAllCardKeys());
                    names = AnkiMediaCleaner.localBookNames(GlobalConfig.getPdfFolder(), GlobalConfig.getImageFolder());
                } catch (IOException ex) {
                    error = "Could not read the media and cards in Anki, so nothing was deleted.\n" + ex.getMessage();
                }
            }
            final AnkiMediaCleaner.Plan finalPlan = plan;
            final Map<String, String> finalNames = names;
            final String finalError = error;
            SwingUtilities.invokeLater(() -> {
                setCursor(Cursor.getDefaultCursor());
                if (finalError != null) {
                    JOptionPane.showMessageDialog(this, finalError, CLEAN_ANKI_IMAGES_TITLE, JOptionPane.ERROR_MESSAGE);
                    return;
                }
                confirmAndDeleteUnusedAnkiImages(handler, finalPlan, finalNames);
            });
        }).start();
    }

    private void confirmAndDeleteUnusedAnkiImages(AnkiConnectHandler handler, AnkiMediaCleaner.Plan plan,
                                                  Map<String, String> names) {
        if (plan.isEmpty()) {
            JOptionPane.showMessageDialog(this, String.format(
                    "No unused DeCor images found in Anki.\nAll %d DeCor images belong to the %d books that still have cards.",
                    plan.keptImages, plan.keptBooks), CLEAN_ANKI_IMAGES_TITLE, JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        java.util.List<String> files = plan.filesToDelete();
        StringBuilder bookList = new StringBuilder();
        for (Map.Entry<String, java.util.List<String>> e : plan.unusedImagesByBook.entrySet()) {
            String key = e.getKey();
            String name = names.getOrDefault(key, "Unknown book, PDF no longer in DeCor (id ..." + key.substring(key.length() - 8) + ")");
            bookList.append(String.format("%5d images   %s%n", e.getValue().size(), name));
        }
        JTextArea area = new JTextArea(bookList.toString().stripTrailing());
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane listPane = new JScrollPane(area);
        listPane.setPreferredSize(new Dimension(560, Math.min(260, 24 + 17 * plan.unusedImagesByBook.size())));

        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.add(new JLabel(String.format("<html>These %d books have images in Anki but no cards there anymore.<br>"
                + "Delete their <b>%d images</b> from Anki?<br>"
                + "Images of the %d books that still have cards (%d images) are kept.</html>",
                plan.unusedImagesByBook.size(), files.size(), plan.keptBooks, plan.keptImages)), BorderLayout.NORTH);
        panel.add(listPane, BorderLayout.CENTER);
        panel.add(new JLabel("<html>Images are moved to Anki's media trash (Tools &rarr; Check Media &rarr; Restore Deleted to undo).<br>"
                + "If you sync one of these books from DeCor again, its images are uploaded again.</html>"), BorderLayout.SOUTH);

        int result = JOptionPane.showConfirmDialog(this, panel, CLEAN_ANKI_IMAGES_TITLE,
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (result != JOptionPane.YES_OPTION)
            return;

        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        new Thread(() -> {
            int deleted = 0;
            String firstError = null;
            for (String file : files) {
                try {
                    handler.deleteMediaFile(file);
                    deleted++;
                } catch (IOException ex) {
                    if (firstError == null)
                        firstError = ex.getMessage();
                }
            }
            final int finalDeleted = deleted;
            final String finalError = firstError;
            SwingUtilities.invokeLater(() -> {
                setCursor(Cursor.getDefaultCursor());
                if (finalError == null) {
                    JOptionPane.showMessageDialog(this, String.format("Deleted %d unused images from Anki.", finalDeleted),
                            CLEAN_ANKI_IMAGES_TITLE, JOptionPane.INFORMATION_MESSAGE);
                } else {
                    JOptionPane.showMessageDialog(this, String.format("Deleted %d of %d images from Anki.\n%d failed: %s",
                            finalDeleted, files.size(), files.size() - finalDeleted, finalError),
                            CLEAN_ANKI_IMAGES_TITLE, JOptionPane.WARNING_MESSAGE);
                }
            });
        }).start();
    }

    private void deletePdfAndData() {
        int result = JOptionPane.showConfirmDialog(this,
                "Delete \"" + pdfName + "\" and all its images and deck data?\nThis cannot be undone.",
                "Delete PDF and data", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (result != JOptionPane.YES_OPTION)
            return;

        String hash = pdfManager.getPdfHash();

        // Delete the PDF file
        File pdfFile = new File(GlobalConfig.getPdfFolder(), pdfName + ".pdf");
        if (pdfFile.exists())
            pdfFile.delete();

        // Delete image files and deck file
        File imageFolder = GlobalConfig.getImageFolder();
        File[] files = imageFolder.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.getName().startsWith(hash)) {
                    file.delete();
                }
            }
        }

        // Reopen with PDF picker
        dispose();
        EventQueue.invokeLater(() -> {
            new MainContainer();
        });
    }

    private void setupMenuBar() {
        JMenuBar menuBar = new JMenuBar();

        JMenu fileMenu = new JMenu("File");
        JMenuItem openItem = new JMenuItem("Open");
        JMenuItem deleteItem = new JMenuItem("Delete PDF and data");
        JMenuItem exitItem = new JMenuItem("Exit");
        fileMenu.add(openItem);
        fileMenu.add(deleteItem);
        fileMenu.addSeparator();
        fileMenu.add(exitItem);

        JMenu editMenu = new JMenu("Action");
        JMenuItem saveItem = new JMenuItem("Save");
        JMenuItem saveAndSyncItem = new JMenuItem("Save and sync with Anki");
        JMenuItem cleanAnkiImagesItem = new JMenuItem("Clean unused images in Anki...");
        editMenu.add(saveItem);
        editMenu.add(saveAndSyncItem);
        editMenu.addSeparator();
        editMenu.add(cleanAnkiImagesItem);

        JMenu settingsMenu = new JMenu("Settings");
        JMenuItem deckNameItem = new JMenuItem("Anki deck name...");
        JMenuItem opacityItem = new JMenuItem("Dialog transparency...");
        settingsMenu.add(deckNameItem);
        settingsMenu.add(opacityItem);

        deckNameItem.addActionListener(e -> {
            changeAnkiDeckName();
        });

        opacityItem.addActionListener(e -> {
            int currentPercent = Math.round((1f - GlobalConfig.getDialogOpacity()) * 100);
            JSlider slider = new JSlider(0, 90, currentPercent);
            slider.setMajorTickSpacing(10);
            slider.setMinorTickSpacing(5);
            slider.setPaintTicks(true);
            slider.setPaintLabels(true);
            int result = JOptionPane.showConfirmDialog(this, slider,
                    "Dialog transparency (%)", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (result == JOptionPane.OK_OPTION) {
                float opacity = 1f - slider.getValue() / 100f;
                GlobalConfig.setDialogOpacity(opacity);
            }
        });

        menuBar.add(fileMenu);
        menuBar.add(editMenu);
        menuBar.add(settingsMenu);

        menuBar.add(Box.createHorizontalGlue());
        imageQuestionLabel = new JLabel();
        imageQuestionLabel.setFont(imageQuestionLabel.getFont().deriveFont(Font.PLAIN, 11f));
        imageQuestionLabel.setVisible(false);
        menuBar.add(imageQuestionLabel);
        menuBar.add(Box.createHorizontalStrut(15));
        sessionCardCountLabel = new JLabel("Cards added: 0");
        sessionCardCountLabel.setFont(sessionCardCountLabel.getFont().deriveFont(Font.PLAIN, 11f));
        sessionCardCountLabel.setForeground(Color.GRAY);
        menuBar.add(sessionCardCountLabel);
        menuBar.add(Box.createHorizontalStrut(15));
        ankiStatusLabel = new JLabel();
        ankiStatusLabel.setFont(ankiStatusLabel.getFont().deriveFont(Font.PLAIN, 11f));
        ankiStatusLabel.setText("Anki: Checking...");
        ankiStatusLabel.setForeground(Color.GRAY);
        menuBar.add(ankiStatusLabel);
        menuBar.add(Box.createHorizontalStrut(10));

        openItem.addActionListener(e -> {
            dispose(); // Close/delete the current JFrame
            EventQueue.invokeLater(() -> {
                pdfName = "";
                getPdfFile(false);
                MainContainer newMainContainer = new MainContainer(pdfName);
                newMainContainer.setVisible(true);
            });
        });

        deleteItem.addActionListener(e -> {
            deletePdfAndData();
        });

        exitItem.addActionListener(e -> {
            System.exit(0);
        });

        saveItem.addActionListener(e -> {
            saveDeck();
        });

        saveAndSyncItem.addActionListener(e -> {
            saveAndSyncAnki();
        });

        cleanAnkiImagesItem.addActionListener(e -> {
            cleanUnusedAnkiImages();
        });

        setJMenuBar(menuBar);
    }

}
