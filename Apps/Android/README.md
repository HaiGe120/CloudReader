# CloudReader for Android

Native Kotlin and Jetpack Compose application. Android 12 (API 31) or newer.

## Download the Android 1.3.1 preview

Open the progress strip, then choose **Aa**. Try Light, Sepia or Dark on the page. In a reflowable book you can also choose a font and adjust its size. Open **•••** for scrolling, one page, two pages, custom paper and text colors, or **Reset appearance**. Two pages fit on wide screens. Reset preserves your custom colors.

Reading time is saved per book on this device. It pauses when you leave the reader or switch apps. In **Settings → Reading**, you can opt in to a quiet notification showing only the time.

[Download the APK](https://github.com/HaiGe120/CloudReader/releases/download/v1.3.1-unified-preview/CloudReader-1.3.1-android-debug.apk) for Android 12 or newer. This debug-signed build is version code 15. See the [release notes, SHA-256 checksums and third-party notices](https://github.com/HaiGe120/CloudReader/releases/tag/v1.3.1-unified-preview).

Use **Find in Book** to search EPUB, TXT, FB2 and PDF files that contain text. **Back** returns to your starting point. Closing the search bar keeps the current match. To ask about an EPUB passage, select it and choose **Ask AI**.

Choose **Rename** in a book’s shelf menu. Use the progress indicator to reveal the controls, jump to another point, or mark a favorite. EPUB now includes a contents list and preserves meaningful links while hiding empty page markers. In Ask AI, use History to find chats for the current book or switch to all conversations.

Shelf covers come from each managed book file, so existing books need no re-import. EPUB and FB2 use embedded artwork, CBZ uses its first image and PDF uses its first page. Books without supported artwork keep the title card.

The 1.3.1 release APK uses the same preview certificate as the public 1.2.1 through 1.2.8 and 1.3.0 releases (SHA-1 `E3:F7:0B:33:F7:71:2E:FC:B3:75:5B:82:59:5F:BF:43:19:1E:11:9B`). The 1.2.0 preview and temporary GitHub Actions test APKs used different certificates. Keep those installations and their data if Android refuses the update.

## Agent access

[Set up the MCP companion](../../Tools/CloudReaderMCP/README.md), then choose **Settings → Agent access → Set up MCP**. Pairing shares library metadata, including all titles. Opening books and changing saved positions requires the separate control switch. Disconnect to end the session.

## Library layout

Use **View and sort** beside **Library** to switch between covers and a list. Choose import order, title, author or last opened. Search by title or author and filter by Reading, Favorites or Finished. Your device remembers the layout and sorting choices.

**Continue Reading** opens the latest unfinished book. It floats above the shelf on compact screens. Wide windows have a larger card beside the shelf. In **View and sort** you can hide this card or show the navigation bar. The gear opens **Settings** in either layout.

## Translate while reading

In **Settings → Reading**, turn on **Translate selected English words** and choose a language. Long-press one English word in TXT, EPUB, FB2 or a PDF. The card appears beside the highlight. Tap the language on the card to change it or **Copy** beside the result to copy the translation. Extend the highlight to a phrase or tap × to dismiss the card. **Translate word** is also available in the native selection menu with automatic translation off.

CloudReader uses the system translator when available. If the system has no suitable translator, the card offers a one-time download for a supported language. Once downloaded, the model works offline. The selected word stays on the device. Automatic language selection follows a supported non-English device language, falling back to Simplified Chinese.

On older Android devices where the PDF viewer cannot select text, enable automatic translation and hold a printed English word. CloudReader recognizes the word near your fingertip on this device. Recognition works best with clear text and may miss unusual fonts.

## Build

Install JDK 17 and Android SDK Platform 37, Build Tools 37, and Platform Tools. Set `JAVA_HOME` to the JDK and `ANDROID_HOME` or `ANDROID_SDK_ROOT` to the SDK; an ignored `Apps/Android/local.properties` with `sdk.dir=...` is also supported by Gradle. Android Studio Device Manager or the Android CLI can create emulators. The Gradle wrapper is the supported build entry point. From the repository root, run the reproducible checks with:

```sh
./scripts/check-android.sh
```

That runs local unit tests, lint, and a debug build through `Apps/Android/gradlew`. The same checks can be run directly from `Apps/Android` with `./gradlew testDebugUnitTest lintDebug assembleDebug`. The debug APK is written to `Apps/Android/app/build/outputs/apk/debug/app-debug.apk`.

Instrumented tests are a separate device check. Connect exactly one authorized test device or emulator, get its serial from `adb devices`, then run from the repository root:

```sh
ANDROID_SERIAL=emulator-5554 ./scripts/check-android-instrumented.sh
```

Replace the example serial with the selected device. The script checks that this is the only online ADB device because Gradle's connected-device task can run against every connected device. Android's command-line test guide describes the connected test task and result locations: [Test from the command line](https://developer.android.com/studio/test/command-line).

## Google Drive setup

Go to **Settings → Sync & Storage**, tap **Connect** on Google Drive, choose an account and approve Drive backup access. No client ID, client secret or Google Cloud project is needed for the standard connection. Android uses native Google Play services authorization. The app maintainer must register the distributed package and signing certificate once. See [Google Drive connection and maintainer setup](../../docs/GOOGLE_DRIVE_SETUP.md).

The 1.2.1 preview hides custom credentials under **Advanced Google settings (optional)** and pairs destination-card colors with the light/dark theme shared with Windows/Linux. Existing custom grants are preserved until the user explicitly chooses **Use standard Google connection**; that choice retains advanced credentials, invalidates only the old Google grant and requires fresh consent. Books and other provider connections are retained. The public 1.2.0 preview has the older credential-heavy layout. See the [1.2.1 release notes](../../docs/releases/1.2.1-google-connect-preview.md) for publication status and the [prior repair evidence](../../docs/engineering/evidence/GOOGLE-CONNECT-UI-01.md) for its earlier source/tests.

Both approved new Google clients were created and verified in the existing project; the older Android registration remains available for the retained 1.2.1 key. Drive API is enabled and the existing audience is **External / In production**. These registration checks do not establish a successful account connection. The owner has not retried personal-account sign-in; live consent, refresh and Drive sync remain **not verified**.

The final 1.2.1 source passed 127 JVM tests, lint and APK assembly in both CI
and the local retained-key build. Its actual published APK passed six disposable
API 31 emulator UI tests: real light/dark standard/Advanced settings and cards
at 320/360dp with 1.5× font. Screenshots were inspected; contrast tests cover
17 text pairs. This does not verify live OAuth, physical devices or installed
updates. See [release evidence](../../docs/engineering/evidence/RELEASE-1.2.1.md).

For optional developer/self-build configuration only, a custom **Web application** client and its secret must belong to the same project as the APK's **Android OAuth registration**. Android clients themselves do not have a secret. Enable the Drive API and configure consent/test users. A Web ID and secret alone cannot replace package/certificate registration. The secret and refresh grant remain encrypted with Android Keystore and excluded from backup/sync manifests. A blank secret retains the saved value only for the same client ID; changed credentials require reconnecting. Custom server-code exchange is an advanced compatibility path, not required for normal native authorization.

To inspect a locally built APK's certificate, run `./gradlew signingReport` and
use the `SHA1` for that variant. A CI runner's debug key can differ from a local
build or earlier preview. Use **Android registration details** in the installed
app or inspect the actual downloaded APK; do not reuse a historical certificate
fingerprint. The package remains `io.github.haige120.cloudreader`.

No developer Web client secret is bundled in Android. Successful authorization with a real Google account has **not** been verified for this release. See [Google authorization](https://developer.android.com/identity/authorization).

Connection status remains visible below the Google row, with optional expandable diagnostics. Returned intents are parsed even when Android reports a non-OK result; errors retain sanitized provider details. Generic error 8 alone does not establish a registration fault, but the explicit `UNREGISTERED_ON_API_CONSOLE` reason now offers registration help rather than only suggesting retries. The account picker alone does not establish successful authorization.

## Reading controls

Readers open with compact progress and a control for reopening the toolbar. TXT and EPUB also support tapping the reading surface to toggle controls. App appearance supports System, Light and Dark.

Opening Ask AI from a book resumes its latest conversation and prepares bounded text near the reading position where available. New book chats enable context by default. Turn it off before sending to exclude book details. Settings supports searchable provider model lists, optional web search, and on-device answers with an already available Gemini Nano model when the device has no network connection.

**Save copy** and **Restore copy** in AI settings transfer a saved profile, its options, and its origin-bound key through Android Credential Manager. Choose a password manager that syncs across your devices. Save another copy after changing settings. Removing a local key leaves earlier password-manager copies under the user's control.


EPUB's **Aa** panel provides serif, sans and monospace fonts, text size, System/Light/Sepia/Dark/Custom colors, scrolling, one page and two pages. Changes are saved on this device and apply to the open book. Two pages use screens at least 600 dp wide, with one page on compact screens; fixed-layout EPUBs retain their original typography. Font and color preferences are shared with TXT, while EPUB's page layout is saved separately. TXT also groups its appearance options under **Aa**. Reading gestures and native text selection remain available while the bar is hidden. See [current reader evidence](../../docs/engineering/evidence/UNIFIED-KOTLIN-01.md) for checks and limits.

Dropbox and pCloud app IDs are configured by the user in Settings. WebDAV, SFTP, and folder sync use user-provided connection details. Credentials are encrypted with an Android Keystore key, are excluded from device backup, and are never included in the shared sync index. Live provider checks require the corresponding provider app registrations and user credentials.

The app implements the current CloudReader schema-v1 sync format. It uses Foundation reference-date seconds, uppercase UUIDs in object names, and lowercase SHA-256 hashes. Local precise reader positions stay on device; the portable progress fraction is synchronized.

The Android 12 instrumentation test covers document-stream import, duplicate display names, CJK TXT bytes, preservation of the source stream, and unsupported-file rejection. The library, TXT reader, and process-restored reading progress were manually checked offline on Android 12; launch and process recreation were checked on Android 16. The current reader/credentials update also has isolated reader UI tests and Android 17 emulator smoke checks; see its evidence file for exact dimensions and results. Physical folding/hinge behavior, broader accessibility, cross-platform sync, and live provider/OAuth checks still need validation.


## Shared Android / Windows / Linux application

The app now compiles its responsive library, navigation, assistant and publication
controls from `Packages/CloudReaderUI`; portable models, remote AI transport and
safe EPUB/FB2/CBZ preparation live in `Packages/CloudReaderKotlin`. The Room v1
database, Android application ID, secure credential keys and imported originals
are retained. The iOS-enabled reader set is the target: EPUB/PDF/TXT plus the new
FB2/CBZ host. MOBI/AZW3/CBR stay storage-only, matching the current iOS gates.

Android picker, external Open and Share use one durable import path and open the
first successful import. Readium stays native; it reopens its publication and
locator after recreation and exposes Ask AI in the text-selection menu. New
FB2/CBZ readers share their preparation/controls with desktop. Physical-device
recreation, gestures and accessibility still require acceptance beyond JVM tests.

Run `bash scripts/build-app.sh android` for isolated build output and a preview
APK. `release.properties` controls all three app versions. The **Android, Windows
and Linux** workflow collects APK/MSI/DEB from one revision only after every job
passes. APKs from this workflow are debug-signed previews; configure stable
release signing before distributing install-preserving production updates.
For 1.2.1, the public APK is the separately recorded local build with the retained
key described above, not the workflow's independently debug-signed APK. Its frozen source/version/signature/digest were verified, and that same APK is
included in the all-platform bundle. Native Apple apps, schema v1, dependencies, SDK minimums,
application IDs and credential-storage identifiers are unchanged by this release.
