# Captions Studio [WIP]

> [!NOTE]
> **Work in Progress (WIP):** This project is currently an active prototype under development. Features, caption presets, and on-device Gemini Nano / AICore support are actively evolving.

An Android video captioning app built with **Jetpack Compose**, **Media3 Transformer**, **ML Kit Pose Detection**, and **Gemini (On-Device Nano + Cloud API)** to automatically generate, style, and burn multilingual & **Hinglish** captions onto voiceover reels while preserving original **4K 60 fps 10-bit HDR** quality.

## Workflow Demo

<p align="center">
  <img src="docs/workflow.gif" width="320" alt="Captions Studio end-to-end workflow recording on Pixel" />
</p>

| Home & Picker | Live No-Overlap Preview | Presets & Cue Timeline |
| :---: | :---: | :---: |
| <img src="docs/screen_home.png" width="230" alt="Home screen" /> | <img src="docs/screen_preview.png" width="230" alt="Live Gym Dynamic caption preview" /> | <img src="docs/screen_presets_cues.png" width="230" alt="5 Presets and Cue Timeline" /> |

## How It Works (Step-by-Step)

1. **Pick a Video:** Tap **Select a Video** to load any voiceover clip from your Android Gallery with live synced playback.
2. **Choose Engine & Language:**
   - **Gemini Nano (`On-Device`):** Decodes audio offline (`PcmAudioDecoder`), runs **ML Kit GenAI Speech Recognition** (`MODE_ADVANCED` with word-level timestamps) via Pixel AICore, and formats captions + hero words locally with **ML Kit GenAI Prompt API** (`genai-prompt:1.0.0`).
   - **Gemini Cloud (`API Key`):** Extracts a lightweight `.m4a` audio track on-device (`AudioExtractor`) and transcribes via `gemini-2.5-flash` using your personal API key (configured via the in-app Settings gear, stored locally only).
   - **Offline SRT / Sample Cues:** Paste any `.srt` file offline or load sample cues to preview styles immediately.
   - **Caption Language:** Switch between **Hinglish**, **English**, **Hindi**, or **Auto**.
3. **Auto Subject Avoidance (Offline):** On-device **ML Kit Pose Detection** scans keyframes and automatically assigns open negative-space zones (`Top`, `Bottom`, `Top Left`, `Mid Left`, `Low Right`, etc.) so subjects, faces, barbells, or spotters are never covered.
4. **Pick a Caption Preset (5 Styles):**
   - **Gym Dynamic (`No-Overlap`)** — All-caps electric-yellow `Poppins Black` hero callouts + crisp white `Poppins Bold` setup/follow-up lines that move dynamically into open space.
   - **Talking Minimal (`1-Line Max`)** — Compact single-line centered captions automatically sliced to never wrap — ideal for talking-to-camera frames.
   - **Editorial Gold (`Two-Tone`)** — White bold setup line + warm-gold `Playfair Display Bold Italic` punchline in the lower-third.
   - **Word Pop (`Hook`)** — High-energy 1–3 word centered bursts with active-word yellow highlight.
   - **Clean Pill (`Classic`)** — Compact lower-third captions on a soft translucent dark pill.
5. **Fine-Tune & Export:** Tap any cue to seek playback, edit wording/hero highlight, or override its placement zone, then tap **Export** to burn captions with **Jetpack Media3 `Transformer`** (`HDR_MODE_KEEP_HDR`) directly to `Movies/CaptionsStudio/` in your Gallery.

## Build & Install on Pixel

```bash
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

- **Package:** `com.raystatic.captionsstudio`
- **Minimum SDK:** Android 8.0 (API 26) · **Target SDK:** API 36
- **Bundled Fonts (SIL OFL):** `Poppins` (`SemiBold`, `Bold`, `ExtraBold`, `Black`) + `Playfair Display` (`Bold Italic`)

## Tech Stack

- **UI:** Kotlin + Jetpack Compose (Material 3 Dark Studio)
- **Video & Export:** Jetpack Media3 (`media3-exoplayer`, `media3-transformer`, `media3-effect`, `media3-ui`)
- **On-Device AI:** ML Kit GenAI Prompt API (`1.0.0`), ML Kit GenAI Speech Recognition (`1.0.0-beta1`), ML Kit Pose Detection (`18.0.0-beta5`)
- **Cloud AI (Optional):** Gemini API (`gemini-2.5-flash`) with structured JSON word timings
