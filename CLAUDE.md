# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What is DeCor

DeCor is a Java Swing desktop app for creating Anki flashcards directly from PDF documents. The user browses a PDF page-by-page, clicks to mark the start and end of a card region (with percentage position within the page), types front/back text, and syncs the cards to Anki via the AnkiConnect plugin.

## Build and Run Commands

```bash
# Run the application
./gradlew run

# Build
./gradlew build

# Run tests
./gradlew test

# Build fat JAR (output: build/libs/DeCor-1.0.jar)
./gradlew customFatJar
```

**How the user launches DeCor:** the `DeCor` command (`/usr/bin/DeCor` → `~/Documents/programming/scripts/deCor.xsh`) runs `cd ~/Documents/programming/DeCor && ./gradlew run`, i.e. straight from source, not from a JAR. Code changes take effect the next time DeCor is launched; no JAR needs rebuilding or copying. An instance that is already running keeps the old code until it is restarted.

**Important:** The app must be run from the project root directory — `AnkiConnectHandler` reads resource files via relative paths like `./src/main/resources/styling.css`.

## Architecture

All source is in `src/main/java/fso/decor/`. Key classes and their roles:

- **Main** — Entry point; sets up FlatLightLaf theme and creates `MainContainer`.
- **MainContainer** (JFrame) — Root UI. Handles PDF selection, scroll pane setup, keybindings (`j/k` scroll unit, `d/u` scroll page, arrows/Page Up/Down/Home/End, `Ctrl+S` save, `Ctrl+A` sync to Anki; all window-wide), zoom (`Ctrl` + mouse wheel around the pointer, `Ctrl+=`/`Ctrl+-`/`Ctrl+0`; 25%–300%), and lazy page loading via a viewport `ChangeListener` that uses each page's actual bounds.
- **Book** (JPanel) — Scrollable container of `Page` objects. Owns the `Deck`. Maps page IDs to `Page` instances.
- **Page** (JPanel) — Represents one PDF page. Its image is loaded on a background pool when near the viewport and freed when far away (`showImage()`/`hideImage()`, EDT only), and painted scaled to the book's zoom (`Book.getZoom()`, 1.0 = the 200-DPI JPG at its native size). Mouse positions are converted to page-image pixels with `toImagePoint()`; card positions are fractions of the page height, so they are zoom-independent. Contains a `ScrollBar` on the left.
- **ScrollBar** — Custom component drawn on the left of each page; visually shows where cards are located on that page.
- **PdfManager** — Wraps PDFBox. Converts PDF pages to JPGs on demand, cached on disk. Identifies PDFs by SHA-512 hash.
- **Deck** — In-memory card store. Loaded from and saved to `{pdfHash}.deck` in the images folder. Serialization uses `‽` as a field delimiter.
- **Card** — A flashcard with `front`, `back`, `beginningPage`, `beginningPercentage`, `endPage`, `endPercentage`, and `id`. Cards spanning multiple pages are tracked on each page.
- **AnkiConnectHandler** — HTTP client for the AnkiConnect API at `http://127.0.0.1:8765`. Creates the "DeCor" Anki model (using templates in `src/main/resources/`), creates decks, transfers media files, and adds new cards.
- **AnkiMediaCleaner** — Decides which DeCor images in Anki's media folder are unused (their book/PDF hash has no note with a matching `cardKey`). Backs *Action → Clean unused images in Anki...*.
- **BookState** — Tracks whether the user has made the first click (start of card region) and stores its coordinates.
- **PageMouseListener** — Handles mouse clicks on a `Page` to initiate card creation (first click sets start, second click opens the card dialog via `CardCreator`).
- **CardCreator** — Shows `CardCreationDialog` for a `CardRegion`, adds the resulting cards to the deck, saves it and syncs them to Anki.
- **CardRegion** — Page range of a card being created (ends normalized) plus the optional question image; `askDeepSeek()` gathers region crops, whole context pages (region pages plus a configurable number before/after, shrunk to the size DeepSeek uses), page text, example fronts (from Anki, else the local deck) and per-PDF instructions.
- **DeepSeekClient** — HTTP client and prompt for the DeepSeek API (`deepseek-flash`, the only model with image input; thinking disabled). Replies use `<card><front>..` tags, not JSON, because LaTeX backslashes get mis-escaped in JSON. Each card starts with an `<answer>` that is ignored when parsing: writing it first keeps the model from giving the answer away on the front. System property `decor.deepseek.address` points it at a stand-in server for testing.
- **DeepSeekJob** — One background request; outcome is delivered on the EDT to the dialog or, if OK was pressed first, to `DelegatedCards`.
- **DelegatedCards** — Per-`Book` list of cards confirmed before DeepSeek finished; failed ones stay until retried/discarded through the menu bar label. In memory only, so leaving the book asks for confirmation.
- **DeepSeekUsage** — Cost of each DeepSeek request, computed from the reply's `usage` tokens with hard-coded prices (update them and `PRICES_AS_OF` if DeepSeek's change), logged to `DeCor/deepseek-usage.csv`; shown in the menu bar.
- **DeepSeekSettings** — Dialogs for the API key and the per-PDF instructions.
- **GlobalConfig** — Static config/path resolver. OS-specific data dirs: Linux `~/.local/share/DeCor/`, Windows `%LOCALAPPDATA%/DeCor/`, macOS `~/Library/Application Support/DeCor/`. Contains `pdf-files/` and `images/` subdirectories. Per-PDF settings are cached per hash; the Anki deck name (default: PDF filename) is persisted in `images/{hash}.deckname`, optional DeepSeek instructions in `images/{hash}.deepseek`, and, for all PDFs, the DeepSeek API key in `DeCor/deepseek-api-key` the user's edited general instructions in `DeCor/deepseek-rules` (absent = `DeepSeekClient.DEFAULT_RULES`), whether DeepSeek starts when the card dialog opens in `DeCor/deepseek-auto-start` (default on; Shift+click skips it) and the number of context pages in `DeCor/deepseek-context-pages` ("before after", default 1 1). Has a `isTest` flag that redirects to isolated test directories.

## Data Flow

1. PDF placed in `DeCor/pdf-files/` (or selected via file chooser and copied there).
2. On load, `PdfManager` computes a SHA-512 hash of the PDF — this hash keys all image files and the `.deck` save file.
3. PDF pages are rendered to `{hash}_{pageNumber:07d}.jpg` in `DeCor/images/` on demand.
4. The `Deck` is loaded from `DeCor/images/{hash}.deck` if it exists.
5. User creates cards; `Ctrl+S` serializes the deck back to that file.
6. `Ctrl+A` saves the deck, then syncs only new cards (`card.isNew() == true`) and their surrounding page images to Anki via AnkiConnect.

## Anki Integration

AnkiConnect must be running (Anki open with the plugin installed) for sync to work. The "DeCor" note type is auto-created on first sync using the HTML/CSS templates in `src/main/resources/`. The deck name defaults to the PDF filename (without `.pdf`) but can be changed per PDF via Settings → Anki deck name; the choice is persisted in `images/{hash}.deckname`. Image filenames sent to Anki are truncated to the last 50 characters (Anki limitation).

Page images are never referenced literally in note fields: the card template builds their names in JavaScript from the `cardKey` field (`{pdfHash}_{cardId}`). Anki's own *Check Media → Delete Unused* therefore treats every DeCor page image as unused and must not be used on them; *Action → Clean unused images in Anki...* removes only images of books that have no notes left (AnkiConnect moves them to Anki's media trash). Question-crop images (`{hash}_q_{timestamp}.jpg`) are referenced literally via `<img src>` in the front field.
