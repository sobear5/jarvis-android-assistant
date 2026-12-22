# Project Context & Conversation Keynotes (For AI Collaborators)

This document summarizes the design goals, decisions, constraints, and current state of **Jarvis** (`com.gravityassist.app`) so any AI collaborator (e.g., Claude) can pick up seamlessly.

## 1. User's Vision
- Build a **supercharged Android Digital Assistant ("Jarvis")** to replace Google Assistant on the user's phone.
- **Zero PC / zero self-hosted server requirement**: Must run standalone on the phone without keeping a personal computer on or paying idle VM hosting fees.
- **Natural live voice & screen awareness**: Long-holding the power button should open a floating assistant overlay directly into a live voice conversation with screen sharing (inspired by Google's Live assistant).
- **Hands-free wake word**: Triggerable via `"Hey Jarvis"` or inline commands like `"Jarvis, could you help me with..."`.
- **Full phone control ("any task on my phone")**: Native Android actions (Maps navigation, alarms, timers, calendar, calls, SMS, apps, generic intents) **plus** on-screen UI automation (reading UI elements, tapping buttons, typing, scrolling, system navigation keys).
- **Next goal**: Integrate **Claude** with this Android assistant app (e.g., as an alternative/additional AI engine, MCP integration, or hybrid workflow).

## 2. Key Architectural Decisions & Platform Constraints
- **Consumer Google AI subscriptions vs. API access**: Consumer Google AI Pro/Ultra subscriptions only cover first-party apps and do not expose an OAuth API for custom Android apps. Therefore, the app connects directly to the **Gemini API** (using an API key from Google AI Studio) with zero intermediate server.
- **Two Gemini API protocols implemented**:
  1. **Gemini Interactions REST API** (`v1` / `v1beta`) in `ai/GeminiInteractionsClient.kt` + `ai/AssistantOrchestrator.kt`: Powers text/chat mode with 3 switchable engines (`gemini-4-hydrogen`, `gemini-4-neon`, and managed cloud `antigravity-preview-09-2026`) plus **Remote Streamable HTTP MCP Servers** (`type: "mcp_server"`).
  2. **Gemini 4 Live WebSocket API** (`models/gemini-4-live`, `BidiGenerateContent` `v1beta`) in `live/GeminiLiveClient.kt` + `live/LiveAudioEngine.kt`: Powers real-time full-duplex voice (`16kHz` AEC PCM mic → `24kHz` PCM speaker with barge-in), studio preset voices (`Aoede`, `Kore`, `Puck`, `Zephyr`, etc.), Google Search, live screen frames (`image/jpeg`), and `NON_BLOCKING` async phone tool calls.
- **Power-Button Overlay & Instant Screen Sharing**:
  - `GravityVoiceInteractionSession.onHandleScreenshot()` automatically receives the OS screenshot on power-button long-press (no permission popup) and passes it via `AssistScreenBridge` to `AssistantOverlayActivity` (translucent floating sheet).
  - `ScreenCaptureService` (`MediaProjection` foreground service) optionally streams continuous ~1 FPS JPEG screen frames into Gemini 4 Live.
- **Hands-Free `"Hey Jarvis"` Caveat**:
  - Android restricts screen-off hardware DSP hotword detection (`AlwaysOnHotwordDetector`) exclusively to privileged OEM/system apps.
  - As a working user-app solution, `JarvisWakeWordService` runs a `microphone` foreground service listening while the phone is awake/unlocked, pauses cleanly when a Live session starts to avoid mic conflicts, and passes any command spoken after `"Jarvis"` straight into Gemini 4 Live.
- **Full UI Touch Automation**:
  - `JarvisAccessibilityService` (`canPerformGestures="true"`, `canRetrieveWindowContent="true"`) powers `read_screen_ui`, `look_at_screen`, `tap_screen`, `type_into_screen`, `scroll_screen`, and `press_system_action`.
  - `screen/ScreenController.kt` runs them as look, act, check: elements are numbered, every action waits for the app to settle and returns the new screen. Coordinates are 0-1000, never pixels, so they match any screenshot size.
  - Jarvis must never be in front of the app it controls. `AssistantOverlayActivity` has its own task and closes itself before a screen action; `LiveBubble` (an accessibility overlay that takes no focus) replaces it.
  - `screen/RiskGate.kt` blocks Send / Buy / Delete style taps until Jarvis has asked and the user has replied. Setting `user_confirmed` alone is not enough.
- **Live session ownership**: `LiveSessionController` (app-wide) owns the conversation, and `LiveSessionService` (microphone foreground service) keeps it alive over other apps. The overlay and bubble are only views.
- **Live tools are `BLOCKING`**: `gemini-4-live` defaults to `NON_BLOCKING`, which lets the model continue before a tap has finished. `BLOCKING` is only allowed while `thinking_level` is unset.
- **Memory**: `memory/MemoryStore.kt` (SQLite) holds the log, facts and aliases. `ContactResolver.kt` turns "mom" into "Mother". `JarvisPrompt.kt` builds the shared instructions for live and chat.

## 3. Current Status (Verified)
- **28 total phone tools** defined in `ai/PhoneToolDefinitions.kt` and executed in `tools/PhoneToolExecutor.kt`.
- **Audio crash fixed**: Replaced fragile background `SpeechRecognizer` calls with main-looper guarded `VoiceController` (text chat) and full-duplex `AudioRecord` (`VOICE_COMMUNICATION` + hardware `AcousticEchoCanceler`) / `AudioTrack` in `LiveAudioEngine`.
- **Build & tests**: `gradle testDebugUnitTest assembleDebug` passes cleanly (27 unit tests; screen control itself still needs checking on a real phone; compiles to `app/build/outputs/apk/debug/app-debug.apk`).

## 4. Key Files to Start Reading
- `app/src/main/AndroidManifest.xml` — Permissions, `AssistantOverlayActivity`, `VoiceInteractionService`, `ScreenCaptureService`, `JarvisWakeWordService`, `JarvisAccessibilityService`.
- `app/src/main/java/com/gravityassist/app/ai/` — `PhoneToolDefinitions.kt` (all 28 tool schemas), `GeminiInteractionsClient.kt`, `AssistantOrchestrator.kt`.
- `app/src/main/java/com/gravityassist/app/live/` — `GeminiLiveClient.kt`, `LiveSessionController.kt`, `LiveBubble.kt`, `LiveAudioEngine.kt`, `ScreenCaptureService.kt`, `AssistScreenBridge.kt`.
- `app/src/main/java/com/gravityassist/app/tools/PhoneToolExecutor.kt` — Native Android intent & Accessibility tool execution.
- `app/src/main/java/com/gravityassist/app/assistant/JarvisAccessibilityService.kt` — UI tree inspection, tap, type, scroll, and global actions.
- `app/src/main/java/com/gravityassist/app/ui/` — `AssistantOverlayActivity.kt`, `AssistantScreen.kt`, `MemorySheet.kt`, `SettingsSheet.kt`.

## 5. Natural Extension Points for Claude Integration
- Add an Anthropic Claude client alongside `GeminiInteractionsClient` (reusing the exact same 28 tool schemas in `PhoneToolDefinitions` and `PhoneToolExecutor`), OR
- Expose Claude / external workflows via **Remote Streamable HTTP MCP Servers** already supported in `SettingsSheet` and `PhoneToolDefinitions`, OR
- Use Gemini 4 Live as the real-time voice/screen frontend while delegating complex multi-step reasoning or coding tasks to a Claude tool/endpoint.
