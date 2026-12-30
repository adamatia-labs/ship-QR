# Snip & QR (`com.snipqr.app`)

Fast, zero-clutter partial screen capture & automatic on-screen QR scanner for Android (`minSdk 29`, `targetSdk 36`).

## Core Features
- **Quick Settings Tile Trigger (`TileService`):** Snip any screen in one tap without persistent floating clutter.
- **Unified Snip & On-Device QR Highlight:** Automatically detects and highlights all QR codes on screen (with anti-phishing domain preview, Wi-Fi password copy, and payment URI support) alongside drag-to-crop actions.
- **Zero Gallery Clutter:** Copies directly to the system clipboard or shares via cache `FileProvider` without polluting Google Photos / Gallery.
- **Pin to Screen:** Pins partial snips as movable, resizable, opacity-adjustable floating sticky notes (`FLAG_NOT_FOCUSABLE` so background typing works seamlessly).
- **100% Offline Privacy:** Bundled ML Kit QR model with `android.permission.INTERNET` stripped from the merged manifest.

## CI/CD (`main` -> Google Play Internal Testing)
Merging or pushing to `main` runs `.github/workflows/deploy-internal.yml`, which executes unit tests, increments `versionCode`, signs a release AAB, and publishes directly to the **Google Play Internal Testing** track.

### Required GitHub Repository Secrets
- `UPLOAD_KEYSTORE_BASE64`: Base64-encoded `upload-keystore.jks`
- `UPLOAD_KEYSTORE_PASSWORD`: Keystore password
- `UPLOAD_KEY_ALIAS`: Upload key alias (`upload`)
- `UPLOAD_KEY_PASSWORD`: Upload key password
- `PLAY_SERVICE_ACCOUNT_JSON`: Google Cloud Service Account JSON granted release access to `com.snipqr.app` in Google Play Console
