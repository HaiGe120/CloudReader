# CloudReader

**It’s 2 a.m. Your book club is asleep. Ask AI.**

CloudReader is an open-source reader for your DRM-free books and comics. Read offline without an account. AI, translation and sync are optional.

[iPhone and iPad](https://apps.apple.com/app/id6825674209) · [Mac](https://apps.apple.com/app/id6825674416) · [Android, Windows and Linux](#downloads) · [What’s new in 1.3](#whats-new-in-13)

<p align="center">
  <img src="https://is1-ssl.mzstatic.com/image/thumb/PurpleSource211/v4/9b/1e/75/9b1e75cf-0c00-2a1a-6f03-0113e70630ec/01-AI.png/600x1300bb.jpg" width="32%" alt="Ask AI about a highlighted passage and see the answer alongside it on iPhone">
  <img src="https://is1-ssl.mzstatic.com/image/thumb/PurpleSource211/v4/95/99/e0/9599e052-4367-5164-02b5-c05f66a4699c/02-Translate.png/600x1300bb.jpg" width="32%" alt="The Spanish translation luz del día appears beside the selected word daylight">
  <img src="https://is1-ssl.mzstatic.com/image/thumb/PurpleSource211/v4/5b/d2/10/5bd21030-034e-51a2-e5b4-b3526efbf4e6/03-Sync.png/600x1300bb.jpg" width="32%" alt="Google Drive, Dropbox and pCloud enabled together in CloudReader’s sync settings">
</p>

**Still thinking about that paragraph?** Highlight it and ask a question. Choose whether to include the passage before you send. Pick up the conversation tomorrow.

**Just one word?** Turn on **Translate selected English words** in **Settings → Reading** and pick a language. Select a word to see its translation right on the page.

**Leaving your laptop behind?** Sync your books, progress, favorites and saved chats, then pick up on your phone. Use Google Drive, Dropbox, pCloud or a combination of the three.

## Downloads

| Device | Get CloudReader | Requirements |
| --- | --- | --- |
| iPhone and iPad | [App Store](https://apps.apple.com/app/id6825674209) | iOS or iPadOS 26+ |
| Mac | [Mac App Store](https://apps.apple.com/app/id6825674416) | macOS 15+ |
| Android | [1.2.8 preview APK](https://github.com/HaiGe120/CloudReader/releases/download/v1.2.8-unified-preview/CloudReader-1.2.8-android-debug.apk) | Android 12+ (API 31), debug signed |
| Windows | [1.2.8 preview MSI](https://github.com/HaiGe120/CloudReader/releases/download/v1.2.8-unified-preview/CloudReader-1.2.8-windows.msi) | Windows 10 or 11 x64, unsigned installer |
| Linux | [1.2.8 preview DEB](https://github.com/HaiGe120/CloudReader/releases/download/v1.2.8-unified-preview/CloudReader-1.2.8-linux.deb) | Debian 12 amd64 |

[1.2.8 release notes and checksums](https://github.com/HaiGe120/CloudReader/releases/tag/v1.2.8-unified-preview) · [All releases](https://github.com/HaiGe120/CloudReader/releases)

**Android upgrades.** The 1.2.8 preview uses the same signing key as 1.2.1 through 1.2.7. If you use 1.2.0, keep your installation and library intact. Its signing key is different, so you can’t upgrade in place.

## What’s new in 1.3

These changes are available to test on **Android, Windows and Linux**.

- **Find a line you remember.** Search EPUB, FB2, TXT or a PDF with selectable text. Preview matches and step through them. Choose **Back** to return to where you started, or close the search bar to keep reading at the match.
- **Find a book by its author.** Search by title or author, then narrow the shelf to **Favorites**, **Reading** or **Finished**. You can mark a book as finished from its menu.
- **Keep your place.** Change the type size or rotate your screen and return to the same passage. EPUB progress now follows the amount of text in each chapter, so the cover no longer counts as a whole chapter.
- **Ask about a selection.** Select a passage in an EPUB and choose **Ask AI**. Review the excerpt and decide whether to include it before sending.
- **Sync your latest position.** Rename a book or add it to Favorites on one device without losing a newer reading position saved on another.

**Trying 1.3 on Android?** Use a separate device or emulator. The test APK has a different signing key from the 1.2.8 preview. Keep your existing app installed to protect your library.

[1.3 source](https://github.com/HaiGe120/CloudReader/tree/codex/reader-1.3.0-tests) · [Test results and downloads](https://github.com/HaiGe120/CloudReader/actions/runs/53002560729)

Sign in to GitHub and choose `app-android`, `app-windows` or `app-linux` under **Artifacts**. These test downloads expire on March 31, 2027. [Download help](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/download-workflow-artifacts)

## Platform support

Read **EPUB, PDF, TXT, FB2 and CBZ** on all five platforms. The Mac app also reads **MOBI, AZW3 and CBR**. Importing a book leaves the original file untouched.

<details>
<summary>Reading and organizing your library</summary>

Choose a theme, change the type size in reflowable books and use **Continue Reading** to reopen your most recent book. Tap or click the progress indicator to bring back the reader controls.

On Android, Windows and Linux, use **Rename** on the featured book or open the **•••** menu on the shelf. Renaming keeps your reading position, favorites and original file. The shelf stays in import order. Android shows the embedded cover of an EPUB or FB2, the first image of a CBZ or the first page of a PDF.

</details>

<details>
<summary>AI, translation and privacy</summary>

Book chats include context by default. This can include the title, highlighted text and nearby pages. Turn off book context before sending to leave those details out. If you use a remote AI provider, your request goes directly to that provider. Compatible providers can also search the web when you enable it.

On supported Apple devices and Android devices with Gemini Nano available, you can ask questions offline. Windows and Linux can use a local model you run yourself. Apple and Android use system translation. On Windows and Linux, automatic translation sends the selected word and target language to your configured model once you enable it.

On Android, Windows and Linux, open **History** to revisit a book’s chats or browse all conversations. You can share a question on Android or save it as text on desktop. On Apple devices, you can sync your AI profile through iCloud Keychain. On Android, you can save or restore a copy through Credential Manager.

[Privacy policy](Apps/AppStore/PRIVACY.md)

</details>

<details>
<summary>Syncing across devices</summary>

You can keep everything on one device. If you turn on sync, your chosen storage can receive books, reading positions, favorites and saved chats, including any book text saved with a conversation. Depending on your platform, you can also use WebDAV, SFTP, iCloud Drive or a folder you choose.

Sync one device at a time. Let the first finish before syncing the next so one device doesn’t overwrite changes it hasn’t seen yet. See the [sync contract](Contracts/v1/README.md).

</details>

<details>
<summary>Settings on Android and Windows</summary>

<p>
  <img src="docs/images/1.2.1/android-settings-dark.png" width="24%" alt="Android 1.2.1 settings in dark mode with Google Connect">
  <img src="docs/images/1.2.1/windows-settings-light.png" width="70%" alt="Windows 1.2.1 settings in light mode">
</p>

</details>

## OpenClaw and MCP

Ask a paired agent “What am I reading?” to get the title and your progress. Pairing shares library titles, book IDs, progress, last-opened times and revisions. The companion excludes book text, file paths and chats from its replies. You decide whether the agent can open a book or change your place during the session. Changes can sync to your other devices.

[Download the companion](https://github.com/HaiGe120/CloudReader/releases/download/v1.2.8-unified-preview/CloudReader-1.2.8-MCP.zip) and follow the [pairing guide](https://github.com/HaiGe120/CloudReader/blob/404d44502a3ee8ae4cd49b63c2702f823b654699/Tools/CloudReaderMCP/README.md). In CloudReader, open **Settings → Agent access → Set up MCP**.

## Build from source

The Apple apps share Swift models and sync code. Android uses Kotlin and Jetpack Compose. Windows and Linux share a Kotlin/JVM desktop app. To build the 1.3 Android, Windows or Linux preview, start with the [tested revision](https://github.com/HaiGe120/CloudReader/tree/28699010a7e095df31848e3defb0ce16ae45b235).

### iOS and iPadOS

Use Xcode 26 or later, the iOS 26 SDK and [XcodeGen](https://github.com/yonaskolb/XcodeGen).

```sh
cd Apps/iOS
xcodegen generate --spec CloudReader.xcodegen.yml
open CloudReader.xcodeproj
```

Select the **CloudReader** scheme and an iOS 26 or later simulator, then run. For a physical device, configure your development team in Xcode. See the [iOS setup guide](docs/IOS_FIRST.md) for signing, imports, provider setup, and AI configuration.

### macOS

Use Xcode 26 or later, the macOS 15 SDK or later and XcodeGen.

```sh
cd Apps/macOS
xcodegen generate --spec CloudReader.xcodegen.yml
open CloudReader.xcodeproj
```

Select the **CloudReader** scheme and run it on **My Mac**.

### Android

With JDK 17 and the Android SDK installed, run these commands from the repository root.

```sh
cd Apps/Android
./gradlew assembleDebug
```

The debug APK is created at `Apps/Android/app/build/outputs/apk/debug/app-debug.apk`. See the [Android guide](Apps/Android/README.md) for checks, emulator setup, and Google Drive registration.

### Windows and Linux

Use JDK 17 on both platforms. Install WiX Toolset 3 and Git Bash on Windows, or Debian packaging tools and native GUI libraries on Linux. Build each installer on its own OS.

```sh
bash scripts/build-app.sh windows   # on Windows
bash scripts/build-app.sh linux     # on Debian 12
```

Each build writes its installer and manifest to `Build/Coordinated/<platform>/`. The **Android, Windows and Linux** workflow builds all three packages from the same revision. See the [desktop setup guide](Apps/Desktop/README.md) and [shared Kotlin implementation plan](docs/engineering/UNIFIED_KOTLIN.md).

Offline development requires no provider account or AI key. See the [contribution guide](CONTRIBUTING.md) for focused changes and safe tests.

## Project documentation

- [Product and platform specification](docs/PROJECT_SPEC.md)
- [Portable sync contract](Contracts/v1/README.md)
- [iOS setup](docs/IOS_FIRST.md)
- [Android setup](Apps/Android/README.md)
- [Google Drive connection and maintainer setup](docs/GOOGLE_DRIVE_SETUP.md) — standard connection, optional Advanced settings and current limits
- [Engineering architecture and implementation plan](docs/engineering/README.md)
- [Changelog](CHANGELOG.md) and [release procedure](docs/RELEASING.md)
- [Contributing](CONTRIBUTING.md), [bug reports / feature requests](https://github.com/HaiGe120/CloudReader/issues/new/choose), and [private security reporting](SECURITY.md)

## Repository layout

```text
Apps/
  iOS/       Native SwiftUI app
  macOS/     Native SwiftUI app
  Shared/    Shared Apple models, sync, AI, and App Intent
  Android/   Native Kotlin and Compose app
  Desktop/   Shared Kotlin/JVM desktop app for Windows and Linux
  Linux/     Linux packaging and native integration
  Windows/   Windows packaging and native integration
docs/        Product and platform documentation
Packages/
  CloudReaderKit/      Swift package and tests
  CloudReaderKotlin/   Portable Kotlin core and contract tests
  CloudReaderUI/       Shared Android/desktop Compose UI
```

The included sample book, **The Open Shelf**, is original text released under CC0 1.0.

## License

CloudReader’s original source is [MIT licensed](LICENSE). Third-party libraries, runtimes, fonts and platform SDKs retain their own licenses. See the [third-party notices](THIRD_PARTY_NOTICES.md).
