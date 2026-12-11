# Secure Video Browser
Android in-app browser that detects videos on a page and shows a Download button.
- Private mode (no cache/cookies kept, wiped on toggle/exit, screenshots blocked)
- HTTPS-only, Safe Browsing, bad-certificate blocking, ad-host blocking, no file/geo access
- Direct files (mp4/webm/mkv...) via DownloadManager; unencrypted HLS (.m3u8) saved as .ts
- DRM / encrypted streams (Netflix, YouTube, etc.) are NOT supported

## Get the APK
1. Push this folder to a GitHub repo (branch `main`).
2. Open the **Actions** tab -> "Build APK" -> open the finished run.
3. Download **SecureVideoBrowser-apk** under Artifacts, unzip, install app-debug.apk.
