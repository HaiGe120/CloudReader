# Changelog

## Android, Windows and Linux 1.3.1 preview — 2027-01-01

- Resume the latest unfinished book from a floating shortcut or a larger card on wide screens. Switch between covers and a list, sort the shelf, and search by title or author.
- Preview font size, font family and paper presets directly on the page. Open the additional options for layout, custom colors and reset.
- See time spent reading each book on this device. Timing pauses in the background. Android can also show an optional time-only notification.
- Open **Settings → Sync & Storage** for destination controls, last sync time and manual sync. AI settings have their own page.

[Downloads and upgrade notes](https://github.com/HaiGe120/CloudReader/releases/tag/v1.3.1-unified-preview) · [Build and test results](https://github.com/HaiGe120/CloudReader/actions/runs/53122476801) · [Upgrade checks](docs/engineering/evidence/RELEASE-1.3.1.md)

## Android, Windows and Linux 1.3.0 preview — 2027-01-01

- Find text in EPUB, FB2, TXT and text-based PDFs. Step through matches and return to your starting passage.
- Search the library by title or author. Filter by Favorites, Reading or Finished and mark a book as finished from the shelf.
- Restore the passage after layout changes, calculate EPUB progress by text length and preserve newer synced positions when a title or favorite changes.
- Select EPUB text to review an Ask AI draft before sending it.

[Downloads and upgrade notes](https://github.com/HaiGe120/CloudReader/releases/tag/v1.3.0-unified-preview) · [Build and test results](https://github.com/HaiGe120/CloudReader/actions/runs/53002560729)

## Android, Windows and Linux 1.2.8 preview — 2026-12-27

- Android now drops old reader locations when sync changes the saved position or replaces a book. Changes to a title or favorite preserve the exact position in an unchanged book.
- Pair OpenClaw or another MCP client with CloudReader from Settings. By default, a paired agent can see titles and progress. Enable control to open a book or change the saved percentage. The app rejects edits based on stale information.
- The MCP companion runs separately on the agent host. Disconnect from Settings to end the session.

## Android, Windows and Linux 1.2.7 preview — 2026-12-27

- Use the panel icon next to Library to show or hide the navigation bar and Continue Reading independently. Android opens with both hidden. Windows and Linux keep both visible by default. Each device remembers its own layout.
- The grid expands into the free space. Settings and a shortcut to resume the most recent book stay in the menu when their panels are hidden. Ask AI, Sync and Import stay available.
- The compact reader and library now show the same whole percentage for a saved position.

## Android, Windows and Linux 1.2.6 preview — 2026-12-27

- The library uses the iOS shelf as its reference, with a rounded search field, cover artwork, a book count and a separate area for the current book on wide screens.
- Books open in scrolling mode by default. Existing layout choices are preserved. The System theme follows the app appearance and the paper colors are closer to iOS.
- Show navigation without resizing the page. Tap the slim progress strip to bring up the title, reading actions and position slider.
- Plain text opens with the title above the first paragraph. The original file and stored character offsets stay intact. Opening a chapter at the start no longer jumps past a leading title on desktop.
- On Android, long-press the translated text to select it. PDF word highlights now follow the text on centered pages when the reader needs on-device recognition.
- Android EPUB shows an opening indicator for slower loads and provides chapter navigation beside the table of contents.

[Download the three-platform preview](https://github.com/HaiGe120/CloudReader/releases/tag/v1.2.6-unified-preview).

## Android, Windows and Linux 1.2.5 preview — 2026-12-27

- Turn on **Translate selected English words** in Reading settings. Highlight one word to see its translation beside the selection. Copy, Ask AI and manual translation remain available.
- Android now lists supported languages even when the system translation service is disabled or missing. Download a language once for offline use and change the target from the card.
- Android can recognize the word under a long press on older PDF readers that lack native selection. FB2 pages wait for their reading style before appearing.
- Windows and Linux use your configured AI provider or local model. Automatic translation is opt-in. Requests exclude book context and web search.

[Download the three-platform preview](https://github.com/HaiGe120/CloudReader/releases/tag/v1.2.5-unified-preview).

## Android, Windows and Linux 1.2.4 preview — 2026-12-26

- Rename a book without changing its original file or reading position. The shelf stays in import order while Continue Reading follows your latest book.
- Jump to a chapter or page and mark favorites in the reader. Reflowable EPUBs keep headings, emphasis and linked notes distinct from empty page markers. Desktop WebKit now opens prepared XHTML chapters correctly.
- Android adds measured TXT pagination and comic scrolling and zoom. Windows and Linux add continuous PDF and comic scrolling, zoom, and chapter links that preserve your place.
- Browse chat history for this book or across the library. Share the current question on Android or save it to a text file on desktop. A late answer no longer restores a deleted conversation.
- Windows and Linux can use an existing local model server for chat and word translation, with optional fallback when the remote provider is unreachable.

[Download the three-platform preview](https://github.com/HaiGe120/CloudReader/releases/tag/v1.2.4-unified-preview).

## Windows and Linux 1.2.3 preview — 2026-11-26

- Existing and newly imported EPUB, FB2 and CBZ books display embedded cover art on the shelf. PDFs display a first-page thumbnail. Books without readable artwork keep their title card.
- Choose System, Light or Dark in Settings. Readers open with compact progress controls that follow the page color. Click the progress indicator to reopen the toolbar.
- Ask AI from a book to resume its latest conversation, or choose New for another conversation about that book. Review the selected passage and nearby text, toggle book context, and send with Ctrl+Enter.
- Search the configured provider’s model list and optionally enable provider web search. Saved API keys are scoped to the provider origin.
- Select a word in a text-based reader or PDF and choose Translate. Confirm the target language to send the word to the configured AI provider. Desktop offline system translation, automatic on-device AI fallback and cross-device credential sync remain open.

The Windows and Debian builds each passed 56 desktop tests and packaged runtime checks. See the [release notes and installer checksums](docs/releases/1.2.3-desktop-preview.md). Installed upgrades and live provider calls remain unverified.

## Android 1.2.3 preview — 2026-11-26

- Show real cover artwork on the Android shelf for existing and newly imported EPUB, FB2, CBZ and PDF books. Books without supported artwork keep their title card.

## Android 1.2.2 preview — 2026-11-26

[Download the Android preview and checksums](https://github.com/HaiGe120/CloudReader/releases/tag/v1.2.2-android-preview).

- Choose system, light or dark appearance and reopen reading controls from the compact progress display.
- Resume a book’s latest conversation or start a new one. Review the selected passage and nearby text, toggle context, and send from the keyboard.
- Search a provider’s model list, enable web search, or use an installed Gemini Nano model when offline on a supported device.
- Translate selected English words with installed Android translation languages.
- Save and restore an AI profile and its API key with Android Credential Manager. Saved keys are bound to their provider origin.

## iOS source preview — 2026-11-26

- Choose System, Light, or Dark for the app. Reader controls follow the page color, including custom paper.
- Read with the toolbar tucked away. A compact progress indicator shows your place and reopens the controls. The status bar stays visible.
- Optionally share the AI profile and its endpoint-bound API key across Apple devices through iCloud Keychain. A supported on-device Apple model can answer when offline and the next online request uses the configured provider again.

This preview follows iOS 1.2.0 build 5. The [build 5 source](https://github.com/HaiGe120/CloudReader/releases/tag/ios-v1.2.0) includes per-book conversations, surrounding-page context, keyboard Send, model browsing, optional web search and selected-word translation.

## 1.2.1 Google connection preview — 2026-11-01

Prerelease: `v1.2.1-google-connect-preview`; compiled source `48d8b5e154bc5b101bb85051d869836e02039069`;
[coordinated run 41315984334](https://github.com/HaiGe120/CloudReader/actions/runs/41315984334). See [release notes](docs/releases/1.2.1-google-connect-preview.md).

### Changed

- Standard Google connection requires no reader-supplied IDs/secrets. Android
  uses native authorization; Windows/Linux bundle the approved Desktop client.
- Optional Advanced settings preserve existing custom credentials/grants until
  an intentional Google mode change. Books and other provider connections stay intact.
- Shared light/dark destination colors and readable actions/descriptions;
  Android root colors/protocol chips follow theme; sanitized connection help.

### Verification and distribution

- 127 Android JVM tests in CI and local release build; lint/APK passed. Six actual
  local-APK API 31 settings UI tests passed, including 1.5× font at 320/360dp.
- 53 tests per Windows/Debian OS, 20 shared-core tests and four collector tests;
  zero failures/errors/skips. Both bundled launchers passed reader/library/settings
  checks and approved Google-default fingerprint comparison. Real screenshots reviewed.
- APK/MSI/DEB share one version/revision. Public Android APK is locally built with
  the retained older key, not CI's temporary key; no private signing key is uploaded.
- **Not an in-place update over public 1.2.0. Do not uninstall or clear data.**
  Older-preview installed update/data retention also remains untested.
- Windows unsigned; installed-OS updates, live Google consent/refresh/backup,
  physical Android, broad accessibility and full iOS parity remain unverified.
- MIT and dependency terms retained, with notices and matching runtime sources.
  Native Apple apps, schema, dependencies, SDK minimums and credential identifiers unchanged.

## 1.2.0 unified preview — 2026-10-31

Prerelease: `v1.2.0-unified-preview`. APK/MSI/DEB compiled from
`6973577172f0da70f752b8f51e76b5dc470975b0`; publication documentation may be newer.

### Added

- Shared Android/Windows/Linux library, navigation, assistant and reader controls.
- TXT/PDF/EPUB/FB2/CBZ adapters, portable progress and local resume.
- Desktop provider adapters, OAuth, durable conversations and OS secret stores.
- Coordinated APK/MSI/DEB collection gated on every platform succeeding.
- Bundled-runtime PDF/WebKit/library checks and actual UI/test evidence.
- Contribution, security, release and third-party distribution guidance.

### Fixed during verification

- Compact toolbar crowding and stale callbacks resetting restored reader positions.
- Odd facing pages, stale desktop anchors after sync, and shelf/chat refresh.
- Desktop startup deadlock, bundled JVM modules, Windows paths and Debian checks.

### Known limits

Not full iOS parity or a signed production release. Live account/AI/sync,
physical Android behavior, installer/update/accessibility matrices and desktop
export/share remain open. Schema-v1 concurrent-writer overwrite risk remains.
See [release notes](docs/releases/1.2.0-unified-preview.md) and
[detailed evidence](docs/engineering/evidence/UNIFIED-KOTLIN-01.md).

Earlier previews remain in [GitHub Releases](https://github.com/HaiGe120/CloudReader/releases).
