**EdgeDeck v0.4.0** lets models that can see and hear take images and audio — from the photo picker, the camera and the mic — and adds a Live mode with camera and voice in and spoken replies out. A short guide now explains how to use the app. Same single APK for the Pixel 10 and the US Galaxy S26; installs over v0.3.x in place.

> [!NOTE]
> **Historical release record:** Qualcomm/S26 runtime details and device-support claims in this note are not current. The current source targets Pixel 10 / Google Tensor G5 for NPU use.

> [!IMPORTANT]
> Images, audio and Live mode are not yet tested on a phone, and NPU execution is still unverified on both devices. EdgeDeck ships no model.

## 🔥 What's New: v0.4.0
* **🖼️ Images and 🎙️ audio in Chat**: for any `.litertlm` whose file declares a vision and/or audio encoder, Chat shows a photo picker, a camera button and a mic button (up to 30 s, 16 kHz WAV). Media are sent as `Content.ImageFile` / `Content.AudioFile` after the text; thumbnails and audio playback appear in the conversation.
    * Support is read from the model file: LiteRT-LM `ModelInfo.inputModalities()` first, else the bundle's `tf_lite_vision_encoder` / `tf_lite_audio_encoder*` sections, with the evidence shown in the Library.
* **🗣️ Live mode**: tap the waveform button in Chat — speak, pause, and your voice (plus the current camera frame for vision models) goes to the model; the reply is spoken sentence by sentence by the phone's text-to-speech (offline voice preferred and shown). Talk over a reply to interrupt it. Everything runs on the phone.
* **📖 How-to guide**: shown on first launch and reopenable from Settings → About — getting and loading a model, CPU/GPU/NPU, chatting, images and audio, Live mode.

## 🔧 Changes
* **Settings**: Vision backend (default GPU), Audio backend (default CPU) and Max images per turn (`EngineConfig.visionBackend` / `audioBackend` / `maxNumImages`); applied on the next load. An encoder backend that fails to initialize is reported by name — never retried silently.
* **Permissions**: `CAMERA` and `RECORD_AUDIO`, requested at runtime only when you use the camera, mic or Live mode; camera captures go through an app-private `FileProvider`.
* **Library**: models imported earlier are re-inspected once at startup to pick up their vision/audio support.
* **Storage**: chat media are kept in app storage, deleted with their conversation, and unreferenced files are cleaned up at startup.
* New dependency: CameraX 1.7.0 (Live mode).

## 🐛 Fixes
* None reported against v0.3.1.

## ⚠️ Known issues
* Untested on device: encoder initialization per backend, empty-text turns (media only), Live-mode turn detection (energy-based) and echo-triggered barge-in on phones without echo cancellation. See [Known limitations](https://github.com/notsogood1/EdgeDeck/blob/main/docs/KNOWN_LIMITATIONS.md) and [install guide](https://github.com/notsogood1/EdgeDeck/blob/main/docs/PIXEL10_INSTALL.md#10-images-audio-and-live-mode).

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.4.0.apk` — release build, `com.edgedeck.app` 0.4.0 (6), arm64-v8a, minSdk 31 | 135,893,725 bytes | `42c2c0ea09bb39799ae4343e34fae9220fad357c66918ae5617d461880586d57` |

SHA-256: `42c2c0ea09bb39799ae4343e34fae9220fad357c66918ae5617d461880586d57`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as previous releases) · 408 unit tests passing (JVM) · Stack: LiteRT-LM 0.20.0, LiteRT 2.4.1, Tensor dispatch 2.4.1, Qualcomm dispatch 2.4.1, QNN 2.52.0, CameraX 1.7.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.3.1...v0.4.0
