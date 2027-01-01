# CloudReader for Windows and Linux

The desktop app shares its library/navigation, assistant UI, portable values,
merge rules, AI transport and EPUB/FB2/CBZ preparation with Android. Native hosts
provide file access, credential storage, PDF rendering and WebKit. The current
reader scope follows the enabled iOS readers: TXT, PDF, EPUB, FB2 and CBZ.
MOBI/AZW3/CBR remain importable storage-only formats.

## Windows and Linux 1.3.1 preview

Open the progress strip, then choose **Aa**. Try Light, Sepia or Dark on the page. In a reflowable book you can also choose a font and adjust its size. Open **•••** for scrolling, one page, two pages, custom paper and text colors, or **Reset appearance**. Two pages fit on wide screens. Reset preserves your custom colors.

Reading time is saved per book on this device. It pauses when you leave the reader or switch apps.

Download the Windows x64 MSI or Debian 12 amd64 DEB from the [unified 1.3.1 preview](https://github.com/HaiGe120/CloudReader/releases/tag/v1.3.1-unified-preview). The release includes SHA-256 checksums, dependency notices and matching runtime source links. Windows uses an unsigned installer.

Use **Find in Book** to search EPUB, FB2, TXT and PDFs with embedded text. **Back** returns to where you started. Close the search bar to stay at a match. Right-click selected EPUB text to choose **Ask AI** and review the draft.

The shelf displays embedded covers and PDF first-page thumbnails. Click the reader’s progress indicator to reopen the controls. Ask AI resumes a book’s latest conversation and lets you review or exclude nearby text before sending with Ctrl+Enter. Settings offers app appearance, model browsing and optional provider web search. Manual translation uses your configured AI provider or local model. In **Settings → Sync & Storage**, choose a folder or connect a provider. Save destination changes before choosing **Sync now**. Use Save question to write the draft or last question to a new text file.

In **Settings → Reading**, enable **Translate selected English words**, choose **Translate to**, then click **Save**. Select one English word in TXT, EPUB, FB2 or a text-based PDF to display the translation beside the selection. Automatic translation is off by default. When enabled, the selected word and target language go to the configured provider without nearby book text or web search. Choose **Local only** before enabling the switch if you want to use a local model. Manual **Translate** remains available.

To use a model already running on your computer, open **Settings → AI settings → On-device AI**. Choose **Local only** or opt into local fallback, enter the local model ID and its port, then save. The server must offer OpenAI-compatible chat completions at `http://127.0.0.1:PORT/v1/chat/completions`. Choose a trusted server that runs the model locally. CloudReader sends no provider API key to that server and requests no web search. Remote only remains the default. Fallback tries your configured provider first on each request and switches to the local model on a connection or name resolution failure. Authentication failures and timeouts do not trigger a second request.

Use **Ctrl+F** on the shelf to find a book or in a text-based book to find a passage. **Esc** closes the appearance panel.

The existing library at `~/.cloudreader-desktop` is retained, including prototype
properties files and UTF-16 TXT offsets. Original imported files are copied. New
metadata writes are staged, deletion records are durable, and credentials stay
outside portable manifests. `CLOUDREADER_DESKTOP_HOME` selects a separate library
for test and development runs.

## Agent access

[Set up the MCP companion](../../Tools/CloudReaderMCP/README.md), then choose **Settings → Agent access → Set up MCP**. Pairing shares library metadata, including all titles. Opening books and changing saved positions requires the separate control switch. Disconnect to end the session.

## Library layout

Use **View and sort** beside **Library** to switch between covers and a list. Choose import order, title, author or last opened. Search by title or author and filter by Reading, Favorites or Finished. Your device remembers the layout and sorting choices.

**Continue Reading** opens the latest unfinished book. It floats above the shelf on compact screens. Wide windows have a larger card beside the shelf. In **View and sort** you can hide this card or show the navigation bar. The gear opens **Settings** in either layout.

## Build

Use JDK 17; coordinated release CI pins Temurin 17.0.20+8. Windows packaging
requires WiX Toolset 3 and Git Bash; Linux packaging requires Debian packaging
tools, a graphical session and native GUI libraries. From the repository root:

```sh
./Packages/CloudReaderKotlin/gradlew -p Apps/Desktop test
./Packages/CloudReaderKotlin/gradlew -p Apps/Desktop run
bash scripts/build-app.sh windows   # on Windows, Git Bash
bash scripts/build-app.sh linux     # on Debian 12
```

`release.properties` owns the Android/Windows/Linux version. The **Android,
Windows and Linux** GitHub workflow builds all three from the same revision and
collects APK/MSI/DEB plus hashes only when every build succeeds. Windows uses
an unsigned preview installer. The release APK is built locally from the same
revision with the retained preview key. The signing key stays off CI. See the
[Android upgrade notes](../Android/README.md) before installing.

Linux requires a graphical session, GTK 3, Fontconfig, X11 compatibility libraries
and a working OpenGL/software graphics stack. JavaFX WebKit and PDFBox are bundled
with the runtime. Linux credentials use `secret-tool` and an unlocked Secret
Service; Windows uses Credential Manager. If storage is unavailable, credentials
are session-only unless the user explicitly enables the disclosed plaintext
fallback and restarts. The fallback is off by default.

## Connections

Folder, Google Drive, Dropbox, pCloud, HTTPS WebDAV and pinned-host-key SFTP use
the same v1 object names and provider namespaces as Apple/Android. A selected
folder contains a `CloudReader/` subdirectory. Google uses `appDataFolder`, not
My Drive. Browser authorization is user-initiated and receives callbacks only on
127.0.0.1. In **Settings → Sync & Storage**, choose **Connect Google Drive**,
choose an account and approve consent. The approved protected build settings are configured. Both actual bundled
launchers proved the expected default client/fingerprint without exposing values.
Optional custom Google credentials are hidden under Advanced. Existing configured
grants are retained until an intentional mode/credential change. The public 1.2.0
preview uses the older manual-credential layout. Shared destination cards now
pair foreground/background colors in light and dark themes across all three apps.
See [Google setup for users and maintainers](../../docs/GOOGLE_DRIVE_SETUP.md)
and [prior repair evidence](../../docs/engineering/evidence/GOOGLE-CONNECT-UI-01.md).
Both approved new Google clients were created and verified; the existing Drive
API is enabled and the audience is **External / In production**. Registration and
consent status do not establish successful account authorization. The owner has
not retried personal-account sign-in; live connection, refresh and Drive sync are
**not verified**. The existing project branding remains unchanged and may still say Rclone.
The earlier repair evidence remains a historical checkpoint; see the final release record.
Dropbox/pCloud registrations need a permitted loopback redirect. Actual consent/refresh requires a configured
application/account and remains a separate live check.

The assistant supports Responses, Chat Completions and Anthropic Messages with
custom HTTPS endpoints. New book conversations enable book context by default.
Review the excerpt or turn off context before sending. Sending with context
enabled saves it in the chat and includes it in selected-destination sync.

## Validation boundaries

The earlier 1.2.1 source `48d8b5e154bc5b101bb85051d869836e02039069`, coordinated
run `41315984334`, passed **53 tests per OS with zero failures/errors/skips** on
Windows Server 2022 and Debian 12. Both bundled launchers passed PDF render,
WebKit load/page turn, actual library UI, light/dark settings and isolated-library
checks, plus approved Google-default presence/fingerprint verification. All four
desktop settings screenshots were visually inspected. Shared contrast tests
cover 17 text pairs. Actual app-image/runtime JAR inventories are retained.

The DEB's application/dependency JAR hashes match the tested image, except a
manifest-only Skiko placeholder proven to differ only in ZIP timestamps; it has
no executable code. Exact package and tested-image inventories are labeled in
[release evidence](../../docs/engineering/evidence/RELEASE-1.2.1.md). These checks
do not install the MSI/DEB or establish OS-vault, broad accessibility, graphics,
scaling or install/update behavior. Those remain target-device acceptance work.
PDF supports dragging over text to select a passage. Comics use bounded image
decoding, adaptive spreads, scrollbars and Ctrl+wheel zoom. Broader publisher-layout
fidelity, physical gestures and screen-reader behavior need target-device acceptance. v1 uses unconditional manifests: synchronize devices
sequentially to reduce concurrent-writer overwrite risk. Live providers and real
Apple↔Android↔desktop round trips require dedicated test accounts/libraries.
Native Apple apps, schema v1, dependencies, SDK minimums, app IDs and
credential-storage identifiers are unchanged by this release.
