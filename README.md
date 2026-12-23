# QuickScan for Android

A free, simple document scanner for Android. Photograph paper documents, get them cropped,
straightened and cleaned up, and share them as a **searchable PDF**. No ads, no account, no cloud:
everything happens on your phone.

## Download

Get the latest `QuickScan-x.y.z.apk` from the [Releases](../../releases/latest) page. Open it on your
phone and allow installs from your browser or file manager when Android asks. Android may warn that
the app is from an unknown developer; that's expected for apps installed outside the Play Store.

Needs Android 10 or newer on a 64-bit (arm64) phone, with Google Play Services. That covers nearly
every phone sold since about 2018.

## Features

- **Scan:** live paper-edge detection with auto-capture, automatic crop and perspective correction,
  filters (auto-enhance, grayscale, black and white), and multiple pages per document. You can also
  import photos from the gallery.
- **Edit pages:** rotate, adjust brightness and contrast, reorder, delete, and add more pages later.
- **Searchable PDF:** on-device OCR adds an invisible text layer, so you can search the PDF and copy
  text from it. Pages are A4 width, about 300–500 KB each, small enough to email. OCR covers
  Latin-alphabet languages (English, Polish, German, Spanish and so on); for other scripts the PDF
  still looks right, but its text won't be searchable.
- **Share or save:** send through any app (Gmail, WhatsApp, Slack, Drive and so on) or save to a
  folder you choose.
- **Library:** past scans stay in the app so you can reopen, rename, extend or re-share them.

## Privacy

QuickScan has no servers and no analytics, and it doesn't have internet permission. Scanning and
text recognition use Google's on-device [ML Kit](https://developers.google.com/ml-kit). The Document
Scanner screen runs inside Google Play Services, which downloads it on first use and follows
Google's own privacy terms. Your documents stay in the app's private storage until you share them.
They're excluded from Google cloud backup but do move to a new phone in a direct phone-to-phone
transfer (Android 12+).

## Build from source

Requirements: JDK 17 and the Android SDK (platform 36).

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Without a `keystore.properties` file, release builds are signed with your debug key. That's fine
for your own phone, but such a build can't update an install of the official APK, so uninstall that
first. To sign with your own key, create `keystore.properties`:

```properties
storeFile=/path/to/your.keystore
storePassword=…
keyAlias=…
keyPassword=…
```

### How it works

| File | Role |
|---|---|
| `MainActivity.kt` | Compose UI: library, document, page editor; launches the ML Kit scanner |
| `Model.kt` | App state and actions (import, edit, reorder, export) |
| `Store.kt` | Each document is a folder with `doc.json`, page JPEGs and cached OCR results |
| `Images.kt` | Import and downscale; page edits are always re-rendered from the original image |
| `Pdf.kt` | PDFBox writes JPEG pages as-is and lays ML Kit OCR lines over them as invisible text |

## License

QuickScan is licensed under the [GNU Affero General Public License v3.0](LICENSE).

It uses Google ML Kit (subject to Google's terms), [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android)
(Apache 2.0) and the Noto Sans font (SIL Open Font License, see
`app/src/main/assets/NotoSans-OFL.txt`).
