package fso.decor;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;

public class GlobalConfig {
    private static final HashMap<String, GlobalConfig> map = new HashMap<>();
    private final String pdfHash;
    private String pdfName = "";
    private String deckName = "";
    private static boolean isTest = false;
    private static float dialogOpacity = 1.0f;

    public static GlobalConfig getInstance(String hash) {
        map.putIfAbsent(hash, new GlobalConfig(hash));
        return map.get(hash);
    }

    public static File getImageFolder() {
        File ret = new File(getBaseFolder(), isTest ? "images-test" : "images");
        if (!ret.exists())
            ret.mkdir();
        return ret;
    }

    public static File getOsBaseFolder() {
        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("win"))
            return getWindowsBaseFolder();
        if (os.contains("mac"))
            return getMacBaseFolder();
        if (os.contains("linux"))
            return getLinuxBaseFolder();
        // TODO: change here to folder picker
        return getLinuxBaseFolder(); 
    }

    public static File getBaseFolder() {
        File ret = new File(getOsBaseFolder(), "DeCor");
        if (!ret.exists())
            ret.mkdir();
        return ret;
    }

    public static File getPdfFolder() {
        File ret;
        if (isTest)
            ret = new File(getBaseFolder(), "pdf-files-test");
        else
            ret = new File(getBaseFolder(), "pdf-files");
        if (!ret.exists())
            ret.mkdir();
        return ret;
    }

    public static int getPageStep() {
        return 300;
    }

    public static int getDpi() {
        return 200;
    }

    public static String getModelName() {
        String ret = isTest ? "testDeCor" : "DeCor";
        return ret;
    }

    public static File getLinuxBaseFolder() {
        String xdgDataHome = System.getenv("XDG_DATA_HOME");
        if (xdgDataHome == null || xdgDataHome.isEmpty())
            xdgDataHome = System.getProperty("user.home") + "/.local/share";

        File ret = new File(xdgDataHome);

        if (!ret.exists())
            ret.mkdirs();

        return ret;
    }

    public static File getWindowsBaseFolder() {
        String localAppData = System.getenv("LOCALAPPDATA");

        File ret = new File(localAppData);

        if (!ret.exists()) {
            System.out.println("Seems like there was an error trying to find the data folder");
            System.exit(1);
        }

        return ret;
    }

    public static File getMacBaseFolder() {
        String localAppData = System.getProperty("user.home") + "/Library/Application Support/";

        File ret = new File(localAppData);

        if (!ret.exists())
            ret.mkdirs();

        return ret;
    }

    public static int getImageFileBufferSize() {
        return 15;
    }

    private GlobalConfig(String pdfHash) {
        this.pdfHash = pdfHash;
        loadDeckName();
    }

    static boolean isTestMode() {
        return isTest;
    }

    static void setTestMode(boolean value) {
        isTest = value;
    }

    public String getPdfName() {
        return pdfName;
    }

    public void setPdfName(String pdfName) {
        this.pdfName = pdfName;
    }

    /**
     * Anki deck used for this PDF. Defaults to the PDF name when the user has
     * not chosen a different deck.
     */
    public String getDeckName() {
        return deckName.isBlank() ? pdfName : deckName;
    }

    public void setDeckName(String deckName) {
        this.deckName = deckName == null ? "" : deckName.trim();
        File deckNameFile = getDeckNameFile();
        try {
            if (this.deckName.isBlank()) {
                Files.deleteIfExists(deckNameFile.toPath());
            } else {
                Files.writeString(deckNameFile.toPath(), this.deckName, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new RuntimeException("Could not save the Anki deck name", e);
        }
    }

    private File getDeckNameFile() {
        return new File(getImageFolder(), pdfHash + ".deckname");
    }

    private void loadDeckName() {
        File deckNameFile = getDeckNameFile();
        if (!deckNameFile.exists())
            return;
        try {
            deckName = Files.readString(deckNameFile.toPath(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            System.err.println("Could not read the Anki deck name from " + deckNameFile + ": " + e.getMessage());
        }
    }

    /** Extra instructions for DeepSeek when it writes cards for this PDF; empty by default. */
    public String getDeepSeekInstructions() {
        return readOrEmpty(getDeepSeekInstructionsFile());
    }

    public void setDeepSeekInstructions(String instructions) throws IOException {
        if (instructions.isBlank())
            Files.deleteIfExists(getDeepSeekInstructionsFile());
        else
            Files.writeString(getDeepSeekInstructionsFile(), instructions.strip(), StandardCharsets.UTF_8);
    }

    private Path getDeepSeekInstructionsFile() {
        return new File(getImageFolder(), pdfHash + ".deepseek").toPath();
    }

    /** The key saved in Settings, else the DEEPSEEK_API_KEY environment variable, else "". */
    public static String getDeepSeekApiKey() {
        String saved = readOrEmpty(getDeepSeekApiKeyFile());
        if (!saved.isEmpty())
            return saved;
        String env = System.getenv("DEEPSEEK_API_KEY");
        return env == null ? "" : env.strip();
    }

    public static void setDeepSeekApiKey(String key) throws IOException {
        Path file = getDeepSeekApiKeyFile();
        Files.deleteIfExists(file);
        if (key.isBlank())
            return;
        // Readable by the user only, from the moment it exists.
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix"))
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(file, key.strip(), StandardCharsets.UTF_8);
    }

    private static Path getDeepSeekApiKeyFile() {
        return new File(getBaseFolder(), isTest ? "deepseek-api-key-test" : "deepseek-api-key").toPath();
    }

    /** The general instructions for DeepSeek (all PDFs): the user's version if there is one, else the default. */
    public static String getDeepSeekRules() {
        String saved = readOrEmpty(getDeepSeekRulesFile());
        return saved.isEmpty() ? DeepSeekClient.DEFAULT_RULES : saved;
    }

    /** Blank or unchanged rules aren't stored, so that they follow later changes of the default. */
    public static void setDeepSeekRules(String rules) throws IOException {
        if (rules.isBlank() || rules.strip().equals(DeepSeekClient.DEFAULT_RULES.strip()))
            Files.deleteIfExists(getDeepSeekRulesFile());
        else
            Files.writeString(getDeepSeekRulesFile(), rules.strip(), StandardCharsets.UTF_8);
    }

    private static Path getDeepSeekRulesFile() {
        return new File(getBaseFolder(), isTest ? "deepseek-rules-test" : "deepseek-rules").toPath();
    }

    /** Whether DeepSeek starts writing as soon as the card dialog opens. On by default, but only once there is a key. */
    public static boolean isDeepSeekAutoStart() {
        return !readOrEmpty(getDeepSeekAutoStartFile()).equals("off");
    }

    public static void setDeepSeekAutoStart(boolean on) throws IOException {
        Files.writeString(getDeepSeekAutoStartFile(), on ? "on" : "off", StandardCharsets.UTF_8);
    }

    private static Path getDeepSeekAutoStartFile() {
        return new File(getBaseFolder(), isTest ? "deepseek-auto-start-test" : "deepseek-auto-start").toPath();
    }

    static final int MAX_DEEPSEEK_CONTEXT_PAGES = 10;

    /** How many whole pages before the marked region DeepSeek is shown, besides the pages of the region. */
    public static int getDeepSeekPagesBefore() {
        return readDeepSeekContextPages()[0];
    }

    /** How many whole pages after the marked region DeepSeek is shown. */
    public static int getDeepSeekPagesAfter() {
        return readDeepSeekContextPages()[1];
    }

    public static void setDeepSeekContextPages(int before, int after) throws IOException {
        Files.writeString(getDeepSeekContextPagesFile(), before + " " + after, StandardCharsets.UTF_8);
    }

    private static int[] readDeepSeekContextPages() {
        String[] saved = readOrEmpty(getDeepSeekContextPagesFile()).split("\\s+");
        int[] pages = {1, 1};
        try {
            for (int i = 0; saved.length == 2 && i < 2; i++)
                pages[i] = Math.max(0, Math.min(MAX_DEEPSEEK_CONTEXT_PAGES, Integer.parseInt(saved[i])));
        } catch (NumberFormatException e) {
            return new int[]{1, 1};
        }
        return pages;
    }

    private static Path getDeepSeekContextPagesFile() {
        return new File(getBaseFolder(), isTest ? "deepseek-context-pages-test" : "deepseek-context-pages").toPath();
    }

    private static String readOrEmpty(Path file) {
        if (!Files.exists(file))
            return "";
        try {
            return Files.readString(file, StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            System.err.println("Could not read " + file + ": " + e.getMessage());
            return "";
        }
    }

    public static float getDialogOpacity() {
        return dialogOpacity;
    }

    public static void setDialogOpacity(float opacity) {
        dialogOpacity = Math.max(0.1f, Math.min(1.0f, opacity));
    }
}
