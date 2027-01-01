# Third-party notices

The Apple apps use Apple frameworks and the following open-source libraries for native SFTP transport and book preparation. Their complete license terms are bundled with both Apple apps in `THIRD_PARTY_NOTICES.txt`; the corresponding source copies are retained in [`ThirdPartyLicenses/`](ThirdPartyLicenses/).

- [ZIPFoundation 0.9.20](https://github.com/weichsel/ZIPFoundation), MIT License (Apple EPUB and comic preparation).
- [Foliate-js](https://github.com/johnfactotum/foliate-js/tree/78914aef4466eb960965702401634c2cb348e9b1) at revision `78914aef4466eb960965702401634c2cb348e9b1` and [fflate 0.8.2](https://github.com/101arrowz/fflate), MIT licenses (offline Apple MOBI/AZW3 decoder; only `mobi.js` and the `unzlibSync` implementation are bundled). Full license texts and source notices are included in the decoder resource `Apps/Shared/KindleDecoder/NOTICE.txt` and retained in `ThirdPartyLicenses/Foliate-js-MIT.txt` and `ThirdPartyLicenses/fflate-MIT.txt`.
- [Citadel 0.12.1](https://github.com/orlandos-nl/Citadel), MIT License.
- [SwiftNIO SSH 0.3.7](https://github.com/Wellz26/swift-nio-ssh), Apache License 2.0.
- [SwiftNIO 2.104.0](https://github.com/apple/swift-nio), Apache License 2.0.
- [Swift Crypto 3.15.1](https://github.com/apple/swift-crypto), Apache License 2.0.
- [Swift Log 1.16.1](https://github.com/apple/swift-log), Apache License 2.0.
- [Swift Atomics 1.3.1](https://github.com/apple/swift-atomics), Apache License 2.0.
- [Swift Collections 1.7.3](https://github.com/apple/swift-collections), Apache License 2.0.
- [Swift ASN.1 1.7.3](https://github.com/apple/swift-asn1), Apache License 2.0.
- [Swift System 1.8.1](https://github.com/apple/swift-system), Apache License 2.0.
- [BigInt 5.7.0](https://github.com/attaswift/BigInt), MIT License.
- [Unrar.swift 0.5.4](https://github.com/mtgto/Unrar.swift/tree/7216007a38ac122dbdeae26cfdaf7f10775c868f), MIT License for the Swift wrapper. The included UnRAR C++ source is covered by Alexander Roshal's UnRAR license, which permits archive handling but prohibits use to develop a RAR-compatible archiver; license, source notice and acknowledgements are retained in `ThirdPartyLicenses/UnrarSwift/`.

Exact dependency revisions are pinned in each Apple project's `project.xcworkspace/xcshareddata/swiftpm/Package.resolved`.

Retained Kotlin/desktop upstream license and attribution copies are in
[`ThirdPartyLicenses/KotlinDesktop/`](ThirdPartyLicenses/KotlinDesktop/), with
repository/ref/path provenance. These copies supplement, not replace, notices
already carried by upstream artifacts and the binary distribution companion.

The Android, Windows and Linux clients also use the following dependencies. Their
upstream artifacts retain their license and third-party notices; desktop packages
include this notice file alongside the application resources.

- [Compose Multiplatform 1.9.0](https://github.com/JetBrains/compose-multiplatform), Apache License 2.0; Android uses AndroidX Compose under Apache License 2.0.
- [Kotlin](https://github.com/JetBrains/kotlin), Kotlin coroutines and serialization, Apache License 2.0.
- [jsoup 1.23.2](https://jsoup.org/), MIT License; shared safe EPUB/FB2 preparation.
- [OpenJFX 21.0.9](https://github.com/openjdk/jfx21u/tree/21.0.9%2B1), GPL version 2 with the Classpath Exception and retained third-party terms; desktop WebKit rendering. The unified release supplies the matching `21.0.9+1` source archive and upstream legal files alongside the binaries.
- [Eclipse Temurin 17.0.20+8](https://github.com/adoptium/temurin17-binaries/releases/tag/jdk-17.0.20%2B8), the bundled desktop Java runtime: GPL version 2 with the Classpath Exception and additional retained notices. Matching source is supplied with the unified release; each runtime retains its `legal/` directory.
- [Skiko 0.9.22.2](https://github.com/JetBrains/skiko/tree/v0.9.22.2), Apache License 2.0, including its retained NOTICE and Skia/native third-party terms. Compose uses Skiko for desktop graphics.
- [Apache PDFBox 3.0.6](https://pdfbox.apache.org/), Apache License 2.0; desktop PDF rendering and text extraction.
- [OkHttp 4.12.0](https://github.com/square/okhttp), Apache License 2.0.
- [mwiede JSch 2.27.3](https://github.com/mwiede/jsch), BSD-3-Clause; [Bouncy Castle 1.83](https://www.bouncycastle.org/), Bouncy Castle License (MIT style).
- Android additionally retains [Readium Kotlin Toolkit 3.4.0](https://github.com/readium/kotlin-toolkit), BSD-3-Clause, and AndroidX PDF, Room, Lifecycle, DataStore and Window libraries under Apache License 2.0. Google Play services authorization remains subject to Google's SDK terms.

Test-only Kindle and RAR fixtures have separate provenance and retained license texts in `Apps/iOS/CloudReaderTests/KindleFixtures/` and `CBRFixtures/`. The libmobi HUFF/CDIC sample is covered by its retained LGPL-3.0-or-later notice; it is not an app resource or decoder dependency.

## Android and Windows additions in 1.3.0

- Android uses [PDFBox-Android 2.0.27.0](https://github.com/TomRoush/PdfBox-Android) for PDF metadata and text extraction on older devices. The APK includes the Apache License 2.0 and the PDFBox, font and related notices in `assets/PDFBox-NOTICES.txt`. A copy is in the notices archive.
- Windows uses [Java Native Access 5.17.0](https://github.com/java-native-access/jna/tree/5.17.0) to check file identity. The archive includes JNA’s license declaration, Apache 2.0 and LGPL 2.1 texts and Maven metadata. The Linux package excludes JNA.

## Binary distribution companion

Keep `CloudReader-1.3.1-third-party-notices.zip` with redistributed packages. It includes dependency notices, attribution, runtime inventories and Maven license metadata. Matching [Java and OpenJFX sources](https://github.com/HaiGe120/CloudReader/releases/tag/v1.3.1-unified-preview) are separate release assets. CloudReader’s MIT license applies to its original code. The dependencies and SDKs retain their own licenses.

Android uses AndroidX Credential Manager (Apache License 2.0) for user-initiated AI profile transfer and Google ML Kit for optional on-device generation. [ML Kit GenAI terms](https://developers.google.com/ml-kit/genai-terms).

The Android 1.3.1 preview uses Google ML Kit [on-device translation](https://developers.google.com/ml-kit/language/translation/android) 17.0.3 and [bundled text recognition](https://developers.google.com/ml-kit/vision/text-recognition/v2/android) 16.0.1. The [translation usage guidelines](https://developers.google.com/ml-kit/language/translation/translation-terms) apply. Google provides the [translation attribution artwork](https://cloud.google.com/translate/attribution). The accompanying CloudReader-1.3.1-third-party-notices.zip includes the additional dependency notices.
