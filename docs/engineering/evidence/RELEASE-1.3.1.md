# CloudReader 1.3.1 preview verification

The [Android, Windows and Linux preview](https://github.com/HaiGe120/CloudReader/releases/tag/v1.3.1-unified-preview) went live on January 1, 2027 at 10:16 UTC. The tag `v1.3.1-unified-preview` points to [the compiled revision](https://github.com/HaiGe120/CloudReader/commit/a96e5ca9565f7520e811b9ebc52e26d736e743da). All five jobs in the [coordinated build](https://github.com/HaiGe120/CloudReader/actions/runs/53122476801) passed. This release uses Android version code 15 and preserves the v1 sync contract.

## Verification

| Environment | Tests passed | Additional checks |
| --- | ---: | --- |
| Shared Kotlin | 56 | Sorting, unfinished books, reading time, locators and sync |
| Android JVM | 144 | Debug APK build and lint |
| Android 12 phone emulator | 74 | 1.3.0 upgrade, EPUB import, author search, reader controls and notification |
| Android 16 tablet emulator | 74 | 1.3.0 upgrade and wide layouts with the keyboard enabled |
| Windows Server 2022 x64 | 94 | Packaged app and MSI payload |
| Debian 12 amd64 with Xvfb | 94 | Packaged app and DEB payload |

The package collector passed four tests. The distributed MCP companion passed 11 tests. There were no skipped tests in the platform reports. Android lint produced zero errors and 55 warnings, including dependency update notices. The build uses the existing dependency versions.

### Android

The upgrade APK was built from the same revision as the GitHub Actions APK with Temurin 17.0.20+8 and the retained debug preview key. All 1,424 ZIP entries matched byte for byte. Its certificate matches the public 1.3.0 APK. Version 1.2.0 and temporary CI APKs use other keys.

Both disposable emulators installed the 1.3.0 APK first. After the update the entire demo book record and the managed file hash were unchanged, including the favorite, reading percentage and local position. Opening Continue Reading restored the same passage at character 489 on the phone and 1,029 on the tablet. The reading areas matched pixel for pixel, excluding system bars and the new timer.

Testing exposed an isolated PDF renderer accessing application settings and a keyboard focus problem when changing the library layout. Both were repaired before the release build. The final suites passed on both screen sizes. On the phone, eight synthetic EPUBs were imported through the system picker. Searching for “maria” found both works by “María Nieve”. The Finished filter retained the search and returned one book. The layout and author sort survived a restart. The optional notification showed only reading time, stayed paused during an app switch and cleared on reader exit.

### Windows and Linux

Both packaged launchers opened a temporary library, rendered the shelf and light and dark storage settings, changed and reset the page appearance, rendered a PDF, turned a WebKit page and completed an isolated MCP round trip. The Google client fingerprints matched the previously approved configuration.

Inspection covered 246 Windows files and 202 Linux files. The MSI contained 65 byte-matched runtime JARs and the DEB contained 64. The remaining JAR on each platform contained only the Skiko manifest. The separately packaged Skiko natives and checksums matched the upstream files.

A second check ran the packaged storage classes from each 1.3.0 and 1.3.1 installer on a local JDK. The new code read the old library with the same book hashes, favorite, renamed title, deleted-book state, TXT offset, EPUB position, custom colors and layout. Saving the new list and author sort kept the other preferences intact.

These checks used disposable data. No physical Android device, native desktop installer upgrade, personal library or live cloud account was used. The Windows MSI is unsigned. The Linux package targets Debian 12 amd64.

## Downloads

All 18 assets were fetched without authentication. Their sizes and SHA-256 digests matched the verified draft, totaling 960,894,425 bytes. The combined archive passed all 14 internal file checks. The 1.3.0 preview and the existing stable release were unchanged.

[All checksums](https://github.com/HaiGe120/CloudReader/releases/download/v1.3.1-unified-preview/SHA256SUMS) · [Build record](https://github.com/HaiGe120/CloudReader/releases/download/v1.3.1-unified-preview/build-provenance.json)

| Installer | SHA-256 |
| --- | --- |
| CloudReader-1.3.1-android-debug.apk | `187447854ac0a8f4fe4d702a498f88aeb69b7e36a341a590e811f0f6cac6572b` |
| CloudReader-1.3.1-linux.deb | `72b6787da9cab753ec9ea1800369f31ebf134a9cf5b27b39db1e756b18c0aa65` |
| CloudReader-1.3.1-windows.msi | `d2a65805e2a5ec1bd9c52035cd13fac9e5ef7f9337962497ff0c05460d436920` |
