# Darren Ai - offline & online AI for Android

Author: Darren Nyabadza (nyabadzadarren@gmail.com), born 10 October 2004.

## What's inside
- Kotlin + Jetpack Compose UI, Room databases, WorkManager notifications
- **Offline**: llama.cpp running **Qwen2-1.5B-Instruct Q3_K_L bundled inside the APK** (`assets/model.gguf`, ~0.9 GB).
  GitHub rejects files over 100 MB, so the model is NOT committed (`*.gguf` is git-ignored); the GitHub Action downloads it
  into `app/src/main/assets/` before building. Building in Android Studio instead? Download the same file yourself and save it
  as `app/src/main/assets/model.gguf`. On first launch the app copies it to private storage (needs ~2 GB free).
  Fixed Qwen-recommended sampling (temp 0.7, top-p 0.8, top-k 20, repeat 1.05), context 2048, 4 threads.
- **Online**: Groq -> Cerebras -> OpenRouter -> Gemini, automatically moving on when a free daily limit (429) is hit.
- Translation layer (slang / broken English), 3-button clarification (2 guesses + Never), multi-question detection,
  15-message short-term memory (separate in-RAM database), permanent author memory, confidence < 75% => "The answer is unknown.",
  safety guardrails, 3 personalities, themes, dark mode, gallery background, to-do (persistent), notes, calculator,
  document understanding (PDF/txt), image understanding (online, supported devices), voice input + TTS (online),
  cloud save through the system file picker (Google Drive etc.), About page in Settings.

## API keys (online mode)
Add to `local.properties` (never commit it) or GitHub repo secrets:
```
GROQ_KEY=...
CEREBRAS_KEY=...
OPENROUTER_KEY=...
GEMINI_KEY=...
```
Keys placed in an APK can be extracted; use only free-tier keys.

## Build
Phone/Termux can't realistically build this. Push to GitHub: the included workflow builds the APK
(Actions tab -> Build APK -> artifact `DarrenAi-apk`). Or open in Android Studio and press Run.
