# WhatsApp Export Unpacker — Android APK

Native Android (Kotlin) port of **WhatsApp Export Unpacker** (`minSdk 26`, `targetSdk 35`).

## Features

- **Direct WhatsApp Share Integration**: In WhatsApp, tap **Export chat → Include media** and choose **WhatsApp Unpacker** directly from the Android Share Sheet (or pick any `.zip` export from storage).
- **On-Device Extraction & Parsing**: Unpacks `.zip` archives (with Zip Slip path-traversal protection) and parses both Android (`DD/MM/YYYY, HH:MM - Sender: ...`) and iOS (`[DD/MM/YYYY, HH:MM:SS] Sender: ...`) WhatsApp exports.
- **Voice & Video Transcription**: Calls the OpenAI Whisper API (`whisper-1`) for `.opus` voice notes and extracts audio tracks from video files on-device using Android's `MediaExtractor` + `MediaMuxer` (no external FFmpeg binary needed).
- **Participant Anonymization**: Keep original names, assign random aliases (`Human Names`, `Generic`, or `Codenames`), or enter custom names per participant.
- **Native PDF & Interactive HTML Viewer**:
  - Generates paginated A4 PDFs (`chat.pdf`) on-device via `android.graphics.pdf.PdfDocument`.
  - Generates an interactive WhatsApp-themed HTML viewer (`chat.html`) viewable inside the app's WebView with inline audio, video, and image lightbox.
- **Audio, Transcriptions & Files Tabs**: Play `.opus` voice messages natively, search & copy transcriptions, and Save or Share `chat.pdf`, `chat.html`, `constructed-chat.txt`, `participants.json`, `audio-index.json`, and `transcriptions.json`.
- **Offline Export Library**: Save unpacked exports locally on your device for offline browsing.

## Build the APK

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

The signed debug APK is generated at:

`android/app/build/outputs/apk/debug/app-debug.apk`

## Install via ADB

```bash
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```
