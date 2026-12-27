# DeCor

A desktop app for creating [Anki](https://apps.ankiweb.net/) flashcards directly from PDF documents.

Browse a PDF page-by-page, click to mark card regions, type your question and answer, and sync everything to Anki — cards are sent immediately when Anki is running, or batched via Ctrl+A.

## Features

- **PDF browsing** — Scroll through PDF pages with vim-style keybindings (j/k for line, d/u for page)
- **Visual card regions** — Click to mark the start and end of a card region on a page; a colored scroll bar shows where cards are located
- **Multi-page cards** — Card regions can span across multiple pages
- **Lazy rendering** — Pages are rendered on demand and cached as JPGs, keeping memory usage low even for large PDFs
- **Direct Anki sync** — Cards are sent to Anki immediately on creation (if connected) via [AnkiConnect](https://ankiweb.net/shared/info/2055492159); also available via Ctrl+A
- **Custom Anki deck names** — Choose which Anki deck a PDF's cards are synced to; the choice is remembered per PDF
- **Cards written by DeepSeek** — Optionally let DeepSeek write a card from the marked region, either to edit before saving or in the background while you keep reading
- **Custom Anki note type** — The "DeCor" model is auto-created on first sync, with a back template that displays the surrounding PDF pages with the card region highlighted
- **Cross-platform** — Works on Linux, Windows, and macOS

## Requirements

- Java 17+
- [Anki](https://apps.ankiweb.net/) with the [AnkiConnect](https://ankiweb.net/shared/info/2055492159) plugin (for syncing cards)

## Installation

### From release

Download the JAR from the [Releases](https://github.com/farleyoli/DeCor/releases) page and run:

```bash
java -jar DeCor-1.0.jar
```

### From source

```bash
git clone https://github.com/farleyoli/DeCor.git
cd DeCor
./gradlew customFatJar
java -jar build/libs/DeCor.jar
```

Or run directly with Gradle:

```bash
./gradlew run
```

**Note:** The app must be run from the project root directory.

## Usage

1. Launch the app and select a PDF (or place PDFs in the `DeCor/pdf-files/` data directory)
2. Browse the PDF using scroll or keyboard shortcuts
3. **Click** on a page to mark the **start** of a card region
4. **Click** again to mark the **end** — a dialog opens to enter the question (front) and extra info (back)
5. Cards sync to Anki automatically if it's running; otherwise press **Ctrl+A** to sync manually
6. Press **Ctrl+S** to save your deck to disk
7. Use **Settings → Anki deck name...** to choose a different Anki deck for the open PDF; the name is remembered the next time you open that PDF

### Writing cards with DeepSeek

In the card dialog, press **Fill with DeepSeek** (or `Ctrl+D`). The first time, you are asked for an API key (also under **Settings → DeepSeek API key...**, or the `DEEPSEEK_API_KEY` environment variable).

Once there is a key, DeepSeek starts by itself whenever the card dialog opens. Hold **Shift** on either click to write that card yourself, or press **Stop** in the dialog. To turn this off, untick **Settings → Start DeepSeek when marking a card**.

- Wait for the fields to be filled in, edit them if needed and press OK; or
- press OK right away: the card is created in the background when DeepSeek is done. The menu bar shows how many cards are being written; if one fails, click there to try again or write it yourself.

Anything typed before pressing the button is used as a draft. **Settings → DeepSeek instructions for this PDF...** adds optional instructions, remembered per PDF.

**Settings → DeepSeek general instructions...** shows the instructions used for every PDF; edit them freely, or press **Back to default**.

The menu bar shows what DeepSeek has cost this month (hover for the last request, the total and your DeepSeek balance). DeCor computes it from the tokens each request used and the prices built into it, so it is off if DeepSeek changes its prices.

**Settings → DeepSeek context pages...** sets how many whole pages before and after the region are sent as context (one each by default).

DeepSeek is sent images of the marked region, of its pages and of the context pages, the text of the region's pages, the fronts of recent cards in the same Anki deck (as style examples), your draft and your instructions.

### Keyboard shortcuts

| Key | Action |
|---|---|
| `j` / `k` | Scroll down / up (small) |
| `d` / `u` | Scroll down / up (large) |
| `Ctrl+S` | Save deck |
| `Ctrl+A` | Save and sync to Anki |
| `Ctrl+D` (card dialog) | Fill with DeepSeek |
| `Shift+Click` | Mark a card without starting DeepSeek |
| `Ctrl+Click` | Delete a card at that position |

### Data locations

| OS | Path |
|---|---|
| Linux | `~/.local/share/DeCor/` |
| Windows | `%LOCALAPPDATA%/DeCor/` |
| macOS | `~/Library/Application Support/DeCor/` |

## License

This project is open source.
