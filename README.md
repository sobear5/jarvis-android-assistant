# Jarvis (GravityAssist) — Standalone AI Phone Assistant for Android

> **AI Collaborator Context:** See [`CONTEXT.md`](CONTEXT.md) for a compressed summary of the conversation history, design decisions, Android constraints, and extension points.

**Jarvis** is a standalone Android Digital Assistant app (Kotlin + Jetpack Compose) that replaces Google Assistant on your phone with zero PC or always-on server required.

## Core Capabilities

- **Gemini 4 Live Voice & Screen Overlay (`models/gemini-4-live`)**:
  - Real-time full-duplex WebSocket voice (`16kHz` AEC mic capture + `24kHz` natural voice playback with instant barge-in interruption).
  - Selectable studio-quality preset voices (`Aoede`, `Kore`, `Puck`, `Zephyr`, `Charon`, `Fenrir`, `Leda`, `Orus`).
  - Translucent floating [`AssistantOverlayActivity`](app/src/main/java/com/gravityassist/app/ui/AssistantOverlayActivity.kt) triggered by power-button long-press or `"Hey Jarvis"`.
  - Automatic OS screenshot capture via [`GravityVoiceInteractionSession.onHandleScreenshot`](app/src/main/java/com/gravityassist/app/assistant/GravityVoiceInteractionSession.kt) + optional continuous ~1 FPS live screen sharing via [`ScreenCaptureService`](app/src/main/java/com/gravityassist/app/live/ScreenCaptureService.kt) (`MediaProjection`).
- **Hands-Free `"Hey Jarvis"` Wake Word**:
  - [`JarvisWakeWordService`](app/src/main/java/com/gravityassist/app/voice/JarvisWakeWordService.kt) listens in the background for `"Hey Jarvis"`, `"OK Jarvis"`, or inline commands like `"Jarvis, navigate to Trader Joe's"` and launches the Live overlay automatically.
- **3 Text-Chat AI Engines + Remote MCP Servers**:
  - **Gemini 4 Hydrogen** (`gemini-4-hydrogen`), **Gemini 4 Neon** (`gemini-4-neon`), and **Google Antigravity Agent** (`antigravity-preview-09-2026`).
  - Plug in any hosted Streamable HTTP **Remote MCP Server** (Zapier, Notion, Home Assistant, GitHub, etc.) directly in Settings.
- **22 Native Android Phone Tools** ([`PhoneToolDefinitions.kt`](app/src/main/java/com/gravityassist/app/ai/PhoneToolDefinitions.kt) & [`PhoneToolExecutor.kt`](app/src/main/java/com/gravityassist/app/tools/PhoneToolExecutor.kt)):
  - **Screen UI Automation** ([`JarvisAccessibilityService.kt`](app/src/main/java/com/gravityassist/app/assistant/JarvisAccessibilityService.kt)): `read_screen_ui`, `tap_screen`, `type_into_screen`, `scroll_screen`, `press_system_action`
  - **Navigation & Places**: `maps_navigate`, `maps_search`
  - **Time & Calendar**: `set_alarm`, `set_timer`, `create_calendar_event`
  - **Communications**: `make_phone_call`, `draft_sms`, `draft_email`
  - **Apps, Media & Web**: `open_app`, `list_installed_apps`, `open_url`, `web_search`, `play_media`
  - **System & Generic Escape Hatch**: `open_settings`, `set_clipboard`, `get_device_context`, `launch_android_intent`

## Build & Test

```bash
gradle testDebugUnitTest assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Setup on Android

1. Install the APK (`adb install -r app/build/outputs/apk/debug/app-debug.apk`).
2. Open **Jarvis → Settings**, paste a Gemini API key from [aistudio.google.com/apikey](https://aistudio.google.com/apikey), and choose your preferred Live Voice.
3. Tap **Enable Screen Touch Control (Accessibility)** and enable **Jarvis**.
4. Tap **Set Jarvis as Default Assistant** and optionally toggle **`"Hey Jarvis"` hands-free wake word** on.
