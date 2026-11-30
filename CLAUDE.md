# CLAUDE.md

Guidance for Claude Code and other AI coding agents working in this repository.

## Project Overview

**Toot Speak for Android (`com.allen0125.tootspeak`)** is the Android port of [Toot Speak](https://github.com/allen0125/toot-speak) (iOS): a Kotlin + Jetpack Compose (Material 3) app for deep English listening practice on material the learner imports — an audio file plus an optional LRC / plain-text transcript. Nothing course-specific is bundled except a small original sample pack.

The learning loop is the Shang Wenjie 5-stage method: Immersion (盲听) → Dictation (听写) → Analysis (精析) → Recitation (背诵) → Retelling (转述).

Data formats are shared with iOS: library JSON and `.tootpack` course packs must stay readable by both apps.

## Commands

JDK 17 and the Android SDK (compileSdk 36) are required; `local.properties` points at the SDK.

```bash
./gradlew testDebugUnitTest   # JVM unit tests (parser, planner, course pack, alignment, AI client)
./gradlew assembleDebug       # debug APK (applicationId suffix .debug)
./gradlew lintDebug           # must stay free of errors (NewApi in particular)
```

Debug builds accept intent extras for screenshots and manual checks (see `MainActivity.handleDebugExtras`):

```bash
adb shell am start -n com.allen0125.tootspeak.debug/com.allen0125.tootspeak.MainActivity \
  --ez import_sample true --es open_lesson first --es stage analysis
```

## Architecture

App-wide singletons live in `AppContainer` (`TootSpeakApp.kt`) and reach Compose through `LocalAppContainer`. Stores expose `StateFlow`s; screens collect them with `collectAsStateWithLifecycle`.

- `model/` — `Lesson`, `LessonSentence`, notes, collocations, progress, vocabulary, `DictationDiffEngine`. Dates are `Double` seconds since 2001-01-01 (`AppleDate`), Swift's default `Date` encoding. `LessonJson` encodes defaults (Swift requires every non-optional key) and omits nulls.
- `data/` — `LibraryStore` (files/Library: `collections.json`, `Lessons/<id>/lesson.json` + audio, offline lexicon lookup), `StudyActivityStore` (progress, daily logs, vocabulary as JSON files), `AppSettings` (SharedPreferences).
- `importing/` — `LessonTextParser` (LRC / text, GB18030 / UTF-16), `LessonHeuristics`, `ImportPlanner` (pure: groups and pairs files, cleans titles), `SafFiles` (fast `DocumentsContract` tree walk), `CoursePack` (streaming ustar `TarWriter` / `TarReader`), `ImportCoordinator` (copies files in, persisted job queue `pending-jobs.json`), `ProcessingWorker` (WorkManager foreground worker that drains the queue).
- `speech/` — alignment. `PcmDecoder` (MediaCodec → 16 kHz mono PCM), `SilenceDetector`, `TextAligner` / `Timings` / `TranscriptSegmenter` (pure, same algorithm as iOS), engines behind `SpeechEngine`:
  - `VoskSpeechEngine` + `VoskModelManager` — offline, works on every vendor ROM, model downloaded or imported from zip.
  - `SystemSpeechEngine` — framework `SpeechRecognizer` fed through `EXTRA_AUDIO_SOURCE` (API 33+), in silence-cut chunks; `Target.OnDevice` or a specific vendor `RecognitionService`.
  - `RecognitionServiceCatalog` — device vendor detection, installed recognition services, per-vendor advice. `SpeechEngineSelector` turns the user's preference into an ordered engine list; `AudioAligner` tries them and falls back to LRC / estimated timings with a note.
- `ai/` — provider presets (same list and URLs as iOS), `AISettingsStore` (keys encrypted with an Android Keystore AES-GCM key, lesson-sharing consent grant), `AIClient` (OpenAI-compatible Chat Completions and Anthropic Messages over OkHttp, behind `AITransport`), `AnalysisPrompts`, `LessonAnalyzer` (overview pass + parallel per-line notes).
- `audio/` — `AudioEngine` (one ExoPlayer, sentence-scoped playback: single / loop / continuous, 20 Hz position flow), `PlaybackService` (Media3 session for notification and lock screen), `ShadowRecorder`, `WordSpeaker` (TTS that falls back to another installed engine when the default has no English).
- `ui/` — Compose screens: `library`, `importing`, `studio` (five stages, tabs + bottom app bar transport), `activity` (heatmap), `vocab`, `settings` (AI, speech engines with diagnostics, privacy, licenses).

## UI guidelines

Follow Material Design 3 and Android conventions rather than the iOS look: top app bars, navigation bar / rail (`NavigationSuiteScaffold`), FABs, segmented buttons, chips, bottom sheets, snackbars, predictive back, edge-to-edge, dynamic colour on Android 12+. Keep the studio focused on the passage: one card at a time, no nested cards. Serif (`StudyType`) for English lesson text, sans-serif for Chinese chrome, monospace for counters. Fixed semantic colours live in `LocalStudyColors` (mastery, missed weak form, near miss, heatmap).

## Vendor compatibility rules

- Never assume Google services exist. Anything that needs them must degrade gracefully (Vosk, process-text intents for translation and dictionaries).
- Gate API-level code with `Build.VERSION.SDK_INT` checks lint can see; keep `lintDebug` clean.
- Vendor recognition services are opt-in only, because they may upload audio.

## Releases

`.github/workflows/release.yml` publishes a signed APK as a GitHub release (`v<versionName>-build.<run number>`) on every push to `main` that touches more than docs; `versionCode` is the workflow run number (`-PversionCode=`). Signing comes from the `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` secrets. Every release must use the same key; never commit a keystore or `keystore.properties`. Bump `versionName` in `app/build.gradle.kts` for a new version.

## Git workflow

Public repository: `https://github.com/allen0125/toot-speak-android` (MIT). Conventional Commits (`feat:`, `fix:`, `refactor:`, `docs:`, `ci:`), messages in English only. Nothing personal goes into the repository: no signing keys, API keys or personal paths (`local.properties` and `keystore.properties` are git-ignored).
