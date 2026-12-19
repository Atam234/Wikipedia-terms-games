# Wikipedia terms flashcards

Flashcard games for Wikipedia terms explained in Tagalog (Definition + Paliwanag).

- `android/` — the native Android app (Java, Android SDK, no WebView). Every term has a real photo from Wikimedia Commons, bundled in `android/assets/pics/`.
- `index.html` — the older web version (48 terms, emoji pictures).
- `data/terms.json` — all terms, their category and their photo credit. This is the source of truth.
- `data/batches/` — the batches as they were pasted in.

## Adding new terms

1. Save the pasted batches as a text file in `data/batches/`, in the same format as before
   (section heading, then ` * Term`, `   * Definition: ...`, `   * Paliwanag: ...`).
2. Run:

   ```
   tools/update.sh data/batches/NEW.txt
   ```

   This adds the new terms (skipping any already in the deck, ignoring case and a trailing
   `(ABC)`), picks each one's category from its section heading, downloads the lead photo of
   its Wikipedia article, writes the app data, bumps the version and builds
   `android/WikipediaTerms-Flashcards.apk`.

3. Check the photos: `python3 tools/flashcards.py sheet /tmp/sheet.png 156` makes a contact
   sheet from term 156 on. To change a photo, add a line to `data/image_overrides.txt`
   (`Term|Wikipedia article` or `Term|File:Commons file.jpg`) and run
   `python3 tools/flashcards.py images --redo "Term"`, then `gen` and `android/build.sh`.

A term with no photo yet shows its first letter on its category colour.

## Building the APK

`android/build.sh` builds and signs the APK with Ubuntu's Android tools
(`apt-get install android-sdk-platform-23 aapt apksigner zipalign dalvik-exchange`).
It signs with `android/debug.keystore`, so each new APK installs as an update over the last.

## Photo credits

Photos are from Wikimedia Commons under their own free licences (CC BY, CC BY-SA, CC0 or
public domain). Each card shows its author and licence, and the app's
"Credits ng larawan" button lists every photo with a link to its source page.
