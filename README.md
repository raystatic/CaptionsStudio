# HinglishCaps

A personal Android app built with **Jetpack Compose**, **Media3 Transformer**, **ML Kit Pose Detection**, and the **Gemini API** to automatically add styled **Hinglish** captions on top of voiceover reels while preserving original **4K 60 fps 10-bit HDR** video quality.

## Features

- **Hindi → Timed Hinglish Transcription:** Extracts a lightweight `.m4a` audio clip on-device (`MediaExtractor` + `MediaMuxer`) and sends only the audio to Gemini (`gemini-2.5-flash`) for natural Roman-script Hinglish captions with word-level timestamps and hero punchline splits.
- **Offline Fallback & Editing:** Paste any `.srt` file offline, load sample cues, or tap any cue in the timeline to edit text, hero phrase, or placement zone.
- **5 Built-in Caption Presets:**
  1. **Gym Dynamic (`No-Overlap`)** — All-caps electric-yellow `Poppins Black` hero callouts + crisp white `Poppins Bold` setup/follow-up lines that dynamically move into open space away from subjects using on-device **ML Kit Pose Detection**.
  2. **Talking Minimal (`1-Line Max`)** — Small, clean single-line centered Hinglish captions automatically sliced to never wrap — ideal for talking-to-camera frames.
  3. **Editorial Gold (`Two-Tone`)** — White bold setup line + larger warm-gold `Playfair Display Bold Italic` punchline in the lower-third.
  4. **Word Pop (`Hook`)** — High-energy 1–3 word centered bursts with active-word electric-yellow highlight.
  5. **Clean Pill (`Classic`)** — Compact lower-third Hinglish captions on a soft dark translucent pill.
- **Original-Quality Export to Gallery:** Uses **Jetpack Media3 `Transformer`** with `CanvasOverlay` + `HDR_MODE_KEEP_HDR` to burn captions at native resolution/HDR and save straight to `Movies/HinglishCaps/`.

## Setup & Install on Pixel

1. Build & install the debug APK directly over USB:
   ```bash
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
2. Open **HinglishCaps**, tap the **Settings (gear)** icon, and paste your personal **Gemini API key** (stored locally on your phone in `SharedPreferences` — never committed to git).
3. Pick any voiceover video from your Gallery, tap **Auto Hinglish**, switch between the 5 presets with live synced preview, and tap **Export**.

## Tech Stack

- Kotlin + Jetpack Compose (Material 3 Dark Studio UI)
- Jetpack Media3 (`media3-exoplayer`, `media3-transformer`, `media3-effect`)
- On-device ML Kit Pose Detection (`com.google.mlkit:pose-detection`)
- Bundled SIL OFL Google Fonts (`Poppins` + `Playfair Display`)
