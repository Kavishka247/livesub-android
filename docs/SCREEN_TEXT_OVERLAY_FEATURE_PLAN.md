# LiveSub screen, text and overlay expansion plan

## Architecture boundary
- Keep video/audio speech translation on the existing Cloudflare-backed audio pipeline.
- Build selected-text translation as a separate on-device/offline-first path using downloadable ML Kit translation models where supported. Do not require the audio server for text translation.
- Do not promise every language pair is available offline; check model support and download availability at runtime.

## Text and screen workflows
- Add Android ACTION_PROCESS_TEXT integration so supported apps can send explicitly selected text to LiveSub after a long-press/select action.
- Provide a LiveSub translation panel with source/target language selection, translated result, and Copy action.
- Add a manual paste/type workflow for messages: enter text in the user's language, translate locally where supported, then copy the result for the user to paste into the chat.
- Add photo OCR as a separate flow using on-device text recognition, then pass recognized text to the offline translation path.
- Screen-wide OCR should be explicit and user initiated; do not continuously read chat content or silently monitor other apps. Respect Android screen-capture consent and app restrictions.

## Floating overlay controls
- Keep the subtitle overlay draggable.
- Add touch resizing with bounded minimum/maximum dimensions and independent width/height controls.
- Add a visible red outline.
- Add a top-right red close (×) control.
- Closing the overlay must stop the active recognition/translation session and release capture resources, not merely hide the view.
- Keep an accessible Stop action in the notification and app screen.

## Implementation and verification
- Implement in small commits so the current audio test workflows remain pinned to their existing commit.
- Build and run Android unit/emulator checks after each UI change.
- Verify selected-text handling with ACTION_PROCESS_TEXT on supported apps; behavior varies by app and Android version.
- Verify OCR scripts and model support before advertising photo/screen translation as complete.
- Test overlay drag, resize, close, and resource cleanup on Android 16 / 4 GB RAM.
