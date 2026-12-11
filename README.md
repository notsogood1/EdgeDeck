# EdgeDeck

<p align="center">
  <img src="docs/assets/edgedeck-logo.svg" alt="EdgeDeck logo" width="112" height="112"/>
</p>

<p align="center">
  <b>On-device LLM chat focused on the Pixel 10 (Google Tensor G5), built on Google AI Edge LiteRT-LM.</b>
</p>

<p align="center">
  <a href="LICENSE"><img alt="License: MPL-2.0" src="https://img.shields.io/badge/license-MPL--2.0-555555?style=flat-square&labelColor=111111"/></a>
  <img alt="Platform: Android" src="https://img.shields.io/badge/platform-Android-555555?style=flat-square&labelColor=111111"/>
  <img alt="API 31+" src="https://img.shields.io/badge/API-31%2B-555555?style=flat-square&labelColor=111111"/>
  <img alt="ABI: arm64-v8a" src="https://img.shields.io/badge/ABI-arm64--v8a-555555?style=flat-square&labelColor=111111"/>
  <img alt="LiteRT-LM 0.20.0" src="https://img.shields.io/badge/LiteRT--LM-0.20.0-555555?style=flat-square&labelColor=111111"/>
  <img alt="LiteRT 2.4.1" src="https://img.shields.io/badge/LiteRT-2.4.1-555555?style=flat-square&labelColor=111111"/>
  <a href="https://github.com/notsogood1/EdgeDeck/releases/latest"><img alt="Latest GitHub release" src="https://img.shields.io/github/v/release/notsogood1/EdgeDeck?include_prereleases&style=flat-square&color=555555&labelColor=111111"/></a>
</p>

<p align="center">
  <a href="#getting-started">Get started</a> |
  <a href="#build-from-source">Build from source</a> |
  <a href="#documentation">Documentation</a> |
  <a href="docs/RELEASE_NOTES_v0.5.5.md">Release notes</a> |
  <a href="#contributing">Contributing</a> |
  <a href="#license">License</a>
</p>

---

### Latest release

**Latest release: v0.5.5** — [release notes](docs/RELEASE_NOTES_v0.5.5.md) |
[download from GitHub Releases](https://github.com/notsogood1/EdgeDeck/releases/latest) |
[all releases](https://github.com/notsogood1/EdgeDeck/releases)

> [!IMPORTANT]
> **Published v0.5.5 status:** the release APK was built successfully and its recorded JVM suite passed
> (452 tests). It has **not yet been tested on a physical Pixel 10**; CPU, GPU and Tensor G5 TPU/NPU execution
> and in-app TPU telemetry remain unverified on-device. EdgeDeck ships **no model**; see [Get a model](#get-a-model).
>
> **Current working-tree status:** the API-server and Tensor-only cleanup edits below are not included in v0.5.5;
> this checkout has not been compiled or tested.
>
> **Working-tree note:** the current source removes the old Qualcomm/S26 NPU path and adds an experimental,
> manually started OpenAI-compatible API server. These changes are not in the published v0.5.5 APK and have
> not been built or device-tested. The API binds all IPv4 interfaces using plain HTTP; LAN/VPN reachability is
> unverified, and Tailscale Funnel is not integrated.

## Overview

EdgeDeck is a local-first Android chat app for LiteRT-LM (`.litertlm`) models. Inference runs entirely
on the phone through **LiteRT-LM 0.20.0** on **LiteRT 2.4.1**, with the **Google Tensor dispatch
runtime 2.4.1** (Google Tensor SDK v2.2) for the Pixel 10 / Tensor G5 TPU/NPU path. The current source
no longer bundles Qualcomm dispatch or QNN runtime code.

It is written in Kotlin with Jetpack Compose, Material 3, Coroutines/Flow, DataStore and Koin, in a
monochrome matte-carbon design: black, charcoal, grays and white only.

EdgeDeck reports what it can prove and nothing more. A backend is only shown as initialized when the
runtime said so, a metric it cannot measure is shown as *Unavailable* (never 0), and a failed backend is
never silently replaced by another one.

### What's new in v0.5.5

* **Security hardening:**
  * imports can't fill the storage or exceed the file's reported size;
  * model files can't make the file reader allocate huge buffers;
  * Hugging Face and update-check responses are read with a size limit;
  * Live mode speaks only with an **offline** voice, so reply text never goes to an online voice (no offline voice →
    replies are shown as text).

### v0.5.4

* **Fixes chats failing with LFM3-Omni-2B on GPU** ([#14](https://github.com/notsogood1/EdgeDeck/issues/14)): the
  audio encoder no longer runs on the GPU, where LiteRT-LM failed to build it when a conversation started. Audio runs
  on the CPU (or on the NPU when the file's audio section is NPU-compiled), as in Google's Gallery app and the model
  cards. "Could not create conversation" now names the backends in use.

### v0.5.3

* **New app icon:** three cards seen edge-on, rising like a deck being dealt. It's an original mark that nods to
  LiteRT, the runtime EdgeDeck is built on, with ascending diagonal strokes, kept in EdgeDeck's monochrome style.
  Used for the launcher (including themed icons), the splash screen, the notification and this README.

### v0.5.2

* **Warns about web builds** ([#13](https://github.com/notsogood1/EdgeDeck/issues/13)): `gemma-4-E4B-it-gpu.litertlm`
  is the LiteRT-LM.js (WebGPU) build, with a GPU Artisan text decoder, and gave garbled replies on a Pixel 10. EdgeDeck
  now detects such files and says so in the Library, the compatibility check and the Hugging Face browser (before
  download), naming the Android file to use instead (e.g. `gemma-4-E4B-it.litertlm`).

### v0.5.1

* **Fixes a chat crash** ([#12](https://github.com/notsogood1/EdgeDeck/issues/12)): the app could close as a reply
  finished ("Key … was already used" in the chat list), because the saved reply and its live placeholder briefly
  shared an id.

### v0.5.0

* **Keeps working when you leave the app** ([#11](https://github.com/notsogood1/EdgeDeck/issues/11)):
  * Model downloads, imports and a reply in progress continue in the background, with the screen off too.
  * A foreground service shows a progress notification with a Cancel action. Cancelling a download keeps the
    partial file.
  * A dropped download resumes by itself from where it stopped (HTTP Range) after a short wait, up to five times.
* **The model stays loaded when you leave** ([#4](https://github.com/notsogood1/EdgeDeck/issues/4)): EdgeDeck never
  unloads it on its own, and work in progress finishes, so you can come back and continue. An optional "Unload model in
  the background" setting (default Never) frees memory after a time you choose, once nothing is running.
* **Crash log** ([#12](https://github.com/notsogood1/EdgeDeck/issues/12)): crashes are saved and shown with a Copy
  button the next time EdgeDeck opens. This covers uncaught exceptions, native crashes, ANRs, and low-memory kills
  while the app was in use. Also in Settings → About → Crash log.

### v0.4.4 (historical release)

* **Fixes the Pixel 10 NPU load failure** ([#1](https://github.com/notsogood1/EdgeDeck/issues/1)): on-device
  diagnostics from v0.4.3 showed LiteRT loading `libLiteRtDispatch_Qualcomm.so` on the Tensor G5. Both dispatch
  libraries are in the one APK (since v0.3.0), and LiteRT loads the first one it finds. EdgeDeck now gives LiteRT a
  per-SoC directory that holds only the matching dispatch library: Google Tensor on Tensor, Qualcomm on Snapdragon.
  Home and the NPU diagnostics show which dispatch library was used.
* **Visible encoder fallback:** if the first NPU attempt fails and the encoders are changed ("Vision moved to GPU",
  "Images and audio off, text only"), a dialog appears after the load. The change and the original error are also
  shown on Home, in the Backend status card and in the chat. The image and mic buttons are disabled when the load
  fell back to text only.
* **License:** EdgeDeck is now under the Mozilla Public License 2.0, with [third-party notices](THIRD_PARTY_NOTICES.md).

### v0.4.3

* **Pixel 10 NPU load failure, continued** ([#1](https://github.com/notsogood1/EdgeDeck/issues/1)): v0.4.2 still failed
  with the same error, so the context setting was not the cause. v0.4.3:
  * declares the Tensor vendor libraries `libedgetpu_tachyon.google.so` and `libedgetpu_client.google.so`, as Google's
    AI Edge Gallery does;
  * if NPU engine creation fails, retries with the text decoder still on the NPU, first with vision GPU + audio CPU,
    then text only, and shows every configuration that failed (the main backend is never switched);
  * if all fail, shows copyable **NPU diagnostics**: Tensor vendor libraries found/loadable by the app, bundled
    LiteRT libraries, and the app's native log for the load.

### v0.4.2

* **Fixes NPU loading of multimodal models** (seen on a Pixel 10 with the official Gemma 4 E2B Tensor_G5 bundle,
  where v0.4.1 failed with `Failed to create engine … litert_compiled_model.cc:578`):
  * On the NPU, EdgeDeck no longer passes a context window or activation precision. The model's built-in context
    sizes and precision are used. Settings hides both controls while the preferred backend is NPU.
  * The vision or audio encoder only runs on the NPU if that part of the model file is compiled for the NPU
    (`DISPATCH_OP`); otherwise an NPU choice runs on LiteRT-LM's default backend (vision GPU, audio CPU) and Home
    says so. In the official Tensor_G5 bundle both encoders are NPU-compiled, so NPU encoders stay on the NPU.
* The Library shows which sections of a model are NPU-compiled.

### v0.4.1

* **KV-cache type shown per model:** read from the bundle's prefill/decode signatures (the official Gemma 4 E2B
  Tensor_G5 bundle: INT8, cache 640/1024/1536/4096). LiteRT-LM 0.20.0 has no runtime KV-cache quantization — the
  type is fixed at conversion — so the app shows it instead of offering a switch that wouldn't work.
* **Activation precision setting** (`EngineConfig.activationDataType`: runtime default, FP16, FP32, INT16, INT8).
* **Context window up to 128K:** Settings offers 64K and 128K. Fixed-KV bundles (all NPU bundles) are clamped to their
  KV-cache length; dynamic-context bundles (typical for CPU/GPU, `ModelInfo.isDynamicContext()`) go up to the model's
  trained context. The Library shows each model's limit; Settings warns about RAM at large sizes.

### v0.4.0

* **Images and audio in Chat:** for models whose file declares a vision and/or audio encoder (LiteRT-LM `ModelInfo`,
  else the bundle's `tf_lite_vision_encoder` / `tf_lite_audio_encoder*` sections), Chat offers a photo picker, the
  camera and a mic button. Media go to the model as `Content.ImageFile` / `Content.AudioFile` after the text.
* **Live mode:** camera + voice in, spoken replies out (Android's on-device TextToSpeech), with automatic turn
  detection and barge-in — everything on the phone.
* Vision/audio encoder backends and max images per turn in Settings.
* **How-to guide:** a short intro on first launch (getting and loading a model, CPU/GPU/NPU, chat, images and
  audio, Live mode); reopen it from Settings → About.

### v0.3.1 (historical release)

* **Runtime update:** LiteRT 2.4.1 with the Google Tensor and Qualcomm dispatch runtimes 2.4.1 (ABI-checked against
  LiteRT-LM 0.20.0); About screen listed all runtime versions. The Qualcomm dispatch was removed from current source.

### v0.3.0 (historical release; Qualcomm/S26 path removed)

* This version introduced a Snapdragon NPU implementation for the Galaxy S26. Its Qualcomm dispatch, QNN runtime,
  Hexagon catalog and S26 product claims are **not present in the current source**; this history describes only the
  older v0.3.0 release. The current NPU target is Pixel 10 (Google Tensor G5).

### v0.2.1

* **No more in-app installation:** the update check shows the new version, its notes and SHA-256 and opens
  the GitHub release page; EdgeDeck no longer downloads or installs APKs (`REQUEST_INSTALL_PACKAGES` and the
  update `FileProvider` removed). Unused Play Core, WorkManager and Room components are stripped from the
  manifest.

### v0.2.0

* **Hugging Face model browser:** search and sort `.litertlm` models in the app, then download with
  resume and SHA-256 verification into the existing import flow.
* **Release-signed build `com.edgedeck.app`:** release builds signed with the same key update in place.
* **Chat quick model switcher** with per-model backend, generation parameters and system prompt.
* **Simpler backend ladder** and **target SoC from the bundle's LiteRT build stamp**.

Full details: [Release notes v0.5.5](docs/RELEASE_NOTES_v0.5.5.md) · [v0.5.4](docs/RELEASE_NOTES_v0.5.4.md) · [v0.5.3](docs/RELEASE_NOTES_v0.5.3.md) · [v0.5.2](docs/RELEASE_NOTES_v0.5.2.md) · [v0.5.1](docs/RELEASE_NOTES_v0.5.1.md) · [v0.5.0](docs/RELEASE_NOTES_v0.5.0.md) · [v0.4.4](docs/RELEASE_NOTES_v0.4.4.md) · [v0.4.3](docs/RELEASE_NOTES_v0.4.3.md) · [v0.4.2](docs/RELEASE_NOTES_v0.4.2.md) · [v0.4.1](docs/RELEASE_NOTES_v0.4.1.md) · [v0.4.0](docs/RELEASE_NOTES_v0.4.0.md) · [v0.3.1](docs/RELEASE_NOTES_v0.3.1.md) · [v0.3.0](docs/RELEASE_NOTES_v0.3.0.md) · [v0.2.1](docs/RELEASE_NOTES_v0.2.1.md) · [v0.2.0](docs/RELEASE_NOTES_v0.2.0.md).

---

## Key features

* **On-device multimodal chat with streaming and Stop:** token-by-token streaming over LiteRT-LM's message
  callback; send images and audio with models that expose those encoders, or use Live mode with voice and camera.
  Stop cancels the native generation.
* **Explicit main backend:** choose CPU, GPU (OpenCL) or TPU/NPU per load; EdgeDeck never silently switches the
  model's main backend. An NPU load may retry with encoder settings changed while keeping the text decoder on NPU;
  the UI reports those changes, and a fully failed load shows the runtime error.
* **Backend ladder:** each backend reports the highest level it has evidence for:
  *Unavailable → Available → Supported → Initialized → Inference active → Telemetry confirmed*, plus
  *Error*. See [Architecture](docs/ARCHITECTURE.md#backend-ladder).
* **Model library:** import through the Android file picker or download from Hugging Face. Every model is
  copied to app-private storage, SHA-256 hashed, de-duplicated and inspected with LiteRT-LM `ModelInfo`
  (no engine load), then given a per-backend compatibility verdict.
* **Target SoC detection:** read from LiteRT-LM `ModelInfo`. When that reports none, it is read from the
  bundle's LiteRT build stamp (TFLite metadata entry `LiteRtStamp`, for example `Google` / `Tensor_G5`),
  with the filename (`_Google_Tensor_G5`) as a clearly marked fallback.
* **Quick model switcher:** switch models from Chat. Backend, generation parameters and system prompt are
  remembered per model.
* **Honest metrics:** every value carries its source (`RUNTIME`, `WALL_CLOCK`, `ANDROID_API`,
  `TENSOR_HOOK`). Performance history keeps the newest 500 records.
* **Experimental OpenAI-compatible API:** current source adds a manually started local endpoint for the loaded model.
  It uses bearer authentication over plain HTTP, is not in v0.5.5, and has no Tailscale Funnel integration; see
  [API server](docs/API_SERVER.md).
* **Limited network access:** Hugging Face is used for model browsing and downloads; GitHub is used for release
  checks (on request, or at launch only if you opted in). A download you start can continue in the background.
  There is no telemetry or analytics.

---

## Compared with other local AI apps

Checked on **2026-11-29** against each project's current README, website or app docs, linked below. "Box" is taken to mean **Chatbox** (Chatbox AI): no well-known local AI app is called just "Box", and Chatbox is the closest widely used match. Desktop apps (Jan, Ollama, LM Studio) and Apple-only apps are included for context, though EdgeDeck is an Android phone app. "Not stated" means the source doesn't say: it doesn't mean the app lacks the feature, and features change often. EdgeDeck's own row lists what it is *built* to do; device testing is still limited (see [Known limitations](docs/KNOWN_LIMITATIONS.md)).

| App | Runtime / model format | Accelerators named by the source | Image / audio input | Platforms | Licence / price | Remote inference APIs |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **EdgeDeck** | LiteRT-LM 0.20.0, `.litertlm` | CPU, GPU (OpenCL), NPU target: Google Tensor G5 (NPU **not yet confirmed working on a phone**, [#1](https://github.com/notsogood1/EdgeDeck/issues/1)) | Images and audio for models that have the encoders, plus Live voice/camera mode | Android 12+ (arm64), APK from GitHub Releases | MPL-2.0, free | Experimental local-model API in current source; Funnel not integrated |
| [Google AI Edge Gallery](https://github.com/google-ai-edge/gallery) (1.0.23) | LiteRT / LiteRT-LM, `.litertlm` | README: not stated. Its source maps NPU/TPU to LiteRT-LM's NPU backend; its model list offers GPU/CPU for Gemma 4 | Yes: "Ask Image", "Audio Scribe", speech recognition and TTS in chat | Android 12+, iOS 17+, macOS | Apache-2.0, free | Not stated |
| [PocketPal AI](https://github.com/a-ghorbani/pocketpal-ai) (v1.24.0) | llama.cpp, GGUF | CPU, GPU and NPU (see linked project docs) | Voice input via Whisper, TTS voices; image input not stated | Android, iOS | MIT; optional one-time "PocketPal Plus" in store builds | Optional online features (web search, remote server) |
| [MLC Chat](https://llm.mlc.ai/docs/deploy/android.html) (MLC LLM) | MLC LLM / TVM, MLC-compiled weights | GPU (details vary by device) | Not stated | Android demo APK (built 2024-09-26), iOS | Apache-2.0, free | Not stated |
| [ChatterUI](https://github.com/Vali-98/ChatterUI) (v0.10.0) | llama.cpp (cui-llama.rn), GGUF | Not stated | Not stated; uses the device's TTS for output | Android (APK); iOS "currently unavailable" | AGPL-3.0, free | Yes (commercial and open-source APIs) |
| [Layla](https://www.layla-network.ai) | GGUF (llama.cpp), LiteRT-LM, PTE (ExecuTorch) | Accelerator details for LLMs not stated | Not stated; TTS with 100+ voices via mini-apps; on-device image generation | Android, iOS | Closed source; free limited APK, full app one-time purchase | Optional "Cloud" mode |
| [SmolChat](https://github.com/shubham0204/SmolChat-Android) (v17) | llama.cpp, GGUF | Not stated (GPU via Vulkan listed as a to-do) | Not stated | Android (Google Play) | Apache-2.0, free | Not stated |
| [MNN Chat](https://github.com/alibaba/MNN/blob/master/apps/Android/MnnLlmChat/README.md) (0.8.3) | Alibaba MNN | App README: not stated | Yes: image-to-text, audio-to-text, text-to-image | Android (Google Play, APK), separate iOS app | Apache-2.0, free | Not stated |
| [Maid](https://github.com/Mobile-Artificial-Intelligence/maid) (v3.0.0) | llama.cpp, GGUF | Not stated | Not stated; TTS via companion app Maise | Android (Google Play) | MIT, free | Yes (Anthropic, Mistral, Ollama, OpenAI and others) |
| [Chatbox](https://github.com/chatboxai/chatbox) (Community Edition v1.24.4) | A client: talks to cloud providers and to local models through Ollama; no built-in on-device runtime stated | n/a (the server runs the model) | Image generation via DALL·E 3; image/voice input not stated | Windows, macOS, Linux, iOS, Android | GPL-3.0 (Community Edition), free | Yes (OpenAI, Claude, Gemini, Azure and others) |
| [Jan](https://github.com/janhq/jan) (v0.8.8) | llama.cpp (bundled engine), models from Hugging Face | Build variants for CPU and CUDA; Metal on Apple Silicon | Not stated | Windows, macOS, Linux (no phone app stated) | Apache-2.0, free | Yes (OpenAI, Anthropic, Mistral, Groq and others); local OpenAI-compatible server |
| [Ollama](https://github.com/ollama/ollama) (v0.40.19) | Ollama runtime, its model library | Not stated in the README | Not stated in the README | macOS, Windows, Linux, Docker (phones only through third-party clients) | MIT, free | Optional cloud models; REST API |
| [LM Studio](https://lmstudio.ai) | LM Studio runtime with MLX and llama.cpp | Not stated on the page checked | Real-time voice transcription (in its "Bionic" agent) | Desktop (download page shows x64; other platforms not checked) | Closed source; price not stated on the page checked | Not stated |
| [Private LLM](https://privatellm.app) | Own quantization (not llama.cpp or MLX), 140+ models | Not stated | Vision models in the "Private LLM 2" beta | iPhone, iPad, Mac | Closed source; one-time purchase, no subscription | Web search in the 2 beta |
| [Locally AI](https://locallyai.app) | MLX | Apple Silicon | Vision models; on-device voice mode | iPhone, iPad, Mac | Not stated | Not stated |
| [Liquid Apollo](https://www.liquid.ai/apollo) | Liquid AI's models (runtime not stated) | Not stated | Not stated | Not stated on the page checked | Not stated | "Cloud-free" per the page |

**Where EdgeDeck differs:**
* **NPU builds for the Pixel's Tensor TPU:** it runs Google's `.litertlm` NPU files and reports each backend step it can prove (available → supported → initialized → inference active → telemetry confirmed) instead of a single "using NPU" label.
* **No silent fallback:** if a backend fails, it doesn't quietly switch to another one.
* **Pixel 10 NPU target:** the current source bundles the Google Tensor dispatch only; Qualcomm/S26 runtime support was removed.

**Where it's narrower:**
* **Formats:** only `.litertlm` files, so no GGUF.
* **Platforms:** Android only, arm64, no app store.
* **Online options:** no cloud inference, agents or image generation. The optional API server exposes the phone's loaded model over plain HTTP on all IPv4 interfaces; LAN/VPN reachability is unverified and Tailscale Funnel is not integrated.
* **Device testing:** much less of it than the established apps.

## Getting started

### Requirements

| | |
| :--- | :--- |
| **Device** | Pixel 10 (Tensor G5) is the target. CPU/GPU may work on other arm64 Android phones; TPU/NPU needs Tensor G5 plus a bundle compiled for it. |
| **Android** | API 31 or newer (minSdk 31, targetSdk 37) |
| **ABI** | `arm64-v8a` only |
| **Storage** | About the model's size free in app storage, plus 64 MiB headroom (the Tensor G5 Gemma 4 bundle needs about 3.3 GB) |

### Installation

1. Download the current release APK from [GitHub Releases](https://github.com/notsogood1/EdgeDeck/releases)
   and check its SHA-256 against the [current release notes](docs/RELEASE_NOTES_v0.5.5.md).
2. Install it:
   ```bash
   adb install -r <release APK>     # package com.edgedeck.app
   ```
   Or open the APK on the phone and allow installs from that source.
3. To update, **Settings → Check for updates** shows the version, notes and SHA-256, then opens the GitHub release
   page. Download the APK there and install it with Android's installer; EdgeDeck does not download or install APKs.

> [!NOTE]
> **Coming from v0.1.0?** That debug build (`com.edgedeck.app.debug`, debug key) is a separate app and cannot be
> updated in place to the release-signed `com.edgedeck.app`. Install the current release APK; the debug and release
> apps can coexist, but their data is separate, so models must be imported into the release app. Later release APKs
> signed with the same key install over the release app in place.

Step-by-step ADB install and TPU verification: [Pixel 10 install](docs/PIXEL10_INSTALL.md).

### Get a model

EdgeDeck ships no model. The recommended bundle is the official Gemma 4 E2B build for Tensor G5 from
[`litert-community/gemma-4-E2B-it-litert-lm`](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm)
(3,206,299,658 bytes, Apache-2.0 per its model card).

**In the app:** open the Hugging Face browser from the Library screen, search for `gemma-4-E2B-it-litert-lm`, pick
`gemma-4-E2B-it_Google_Tensor_G5.litertlm` and download. The download resumes after interruptions and is
verified with SHA-256 before it is imported.

**Manually:** download on a computer, then import with **Library > Import**:

```bash
curl -L -o gemma-4-E2B-it_Google_Tensor_G5.litertlm \
  https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it_Google_Tensor_G5.litertlm
sha256sum gemma-4-E2B-it_Google_Tensor_G5.litertlm
# 72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191
adb push gemma-4-E2B-it_Google_Tensor_G5.litertlm /sdcard/Download/
```

For CPU/GPU, the same repository provides `gemma-4-E2B-it.litertlm` (2,588,147,712 bytes). Use bundles as
downloaded; EdgeDeck never modifies model files. More: [Model import](docs/MODEL_IMPORT.md).

---

## Build from source

EdgeDeck is built with **AGP 9.5.3**, **Kotlin 2.4.21** and **Gradle 9.9.3** (wrapper), on JDK 21,
against compileSdk **37.2**. All native code comes from prebuilt AARs; no NDK is needed.

```bash
git clone https://github.com/notsogood1/EdgeDeck.git
cd EdgeDeck/EdgeDeck

# Debug build (com.edgedeck.app.debug) + unit tests
./gradlew assembleDebug :domain:test testDebugUnitTest

# Release build (com.edgedeck.app)
./gradlew assembleRelease
```

GitHub Actions runs the same debug/release assembly and JVM test suite on pull requests and pushes to `main`; the CI
release build is unsigned because release signing material is never stored in the repository.

Release signing is configured outside git. Point the Gradle property `edgedeck.signing.properties` (for
example in `~/.gradle/gradle.properties`) at a properties file with `storeFile`, `storePassword`,
`keyAlias` and `keyPassword`. Without it, the release build is unsigned. Keystores and signing files are
ignored by `.gitignore`.

> [!NOTE]
> **ARM64 Linux build hosts** (EdgeDeck is developed on a Raspberry Pi 4): Google publishes aapt2 for
> x86-64 only. EdgeDeck uses aapt2 2.20 built natively from AOSP `android-17.0.0_r1`, wired in through
> `~/.gradle/gradle.properties`:
> ```
> android.aapt2FromMavenOverride=$HOME/edgedeck/toolchain/bin/aapt2
> org.gradle.java.home=/usr/lib/jvm/java-21-openjdk-arm64
> ```
> See [aapt2 on ARM64](docs/AAPT2_ARM64.md). On x86-64 hosts, the stock aapt2 from Google Maven works.

### Repository layout

| Path | Contents |
| :--- | :--- |
| `EdgeDeck/` | Android project: `:domain`, `:data`, `:inference`, `:app` |
| `docs/` | Documentation and release notes |
| `toolchain/` | Native aapt2 build scripts (`aapt2-build/`); fetched sources and binaries are not committed |

Release APKs are attached to [GitHub Releases](https://github.com/notsogood1/EdgeDeck/releases), not
committed.

---

## Documentation

| Document | What it covers |
| :--- | :--- |
| [Architecture](docs/ARCHITECTURE.md) | Modules, DI, data flows, backend ladder, persistence, network use |
| [Model import](docs/MODEL_IMPORT.md) | File picker and Hugging Face paths, validation, compatibility, recovery |
| [Inference](docs/INFERENCE.md) | LiteRT-LM usage, backends, Tensor NPU, telemetry, metric sources |
| [API server](docs/API_SERVER.md) | Experimental OpenAI-compatible local API, manual controls and Funnel limitations |
| [Pixel 10 install](docs/PIXEL10_INSTALL.md) | ADB install, model, logs, TPU verification steps |
| [Versions](docs/VERSIONS.md) | Exact toolchain and library versions |
| [Known limitations](docs/KNOWN_LIMITATIONS.md) | What is unverified, and what is by design |
| [Test results](docs/TEST_RESULTS.md) | Build and unit test results |
| [aapt2 on ARM64](docs/AAPT2_ARM64.md) | Building aapt2 natively for a linux-arm64 build host |
| [Release notes v0.5.5](docs/RELEASE_NOTES_v0.5.5.md) | What's new in v0.5.5 |
| [Release notes v0.5.4](docs/RELEASE_NOTES_v0.5.4.md) | What's new in v0.5.4 |
| [Release notes v0.5.3](docs/RELEASE_NOTES_v0.5.3.md) | What's new in v0.5.3 |
| [Release notes v0.5.2](docs/RELEASE_NOTES_v0.5.2.md) | What's new in v0.5.2 |
| [Release notes v0.5.1](docs/RELEASE_NOTES_v0.5.1.md) | What's new in v0.5.1 |
| [Release notes v0.5.0](docs/RELEASE_NOTES_v0.5.0.md) | What's new in v0.5.0 |
| [Release notes v0.4.4](docs/RELEASE_NOTES_v0.4.4.md) | What's new in v0.4.4 |
| [Release notes v0.4.3](docs/RELEASE_NOTES_v0.4.3.md) | What's new in v0.4.3 |
| [Third-party notices](THIRD_PARTY_NOTICES.md) | Licenses of bundled libraries |
| [How EdgeDeck works](docs/HOW_IT_WORKS.md) | Plain-language guide to the codebase: modules, model pipeline, backends and NPU dispatch, chat flow, context/KV cache, media and Live mode, background work, settings, build and release, open questions |
| [Converting your own model](docs/CUSTOM_MODELS.md) | Non-Google vision model (LFM2-VL) to `.litertlm`: Kaggle notebook, context size, what isn't possible |
| [Release notes v0.4.2](docs/RELEASE_NOTES_v0.4.2.md) | What's new in v0.4.2 |
| [Release notes v0.4.1](docs/RELEASE_NOTES_v0.4.1.md) | What's new in v0.4.1 |
| [Release notes v0.4.0](docs/RELEASE_NOTES_v0.4.0.md) | What's new in v0.4.0 |
| [Release notes v0.3.1](docs/RELEASE_NOTES_v0.3.1.md) | What's new in v0.3.1 |
| [Release notes v0.3.0](docs/RELEASE_NOTES_v0.3.0.md) | What's new in v0.3.0 |
| [Release notes v0.2.1](docs/RELEASE_NOTES_v0.2.1.md) | What's new in v0.2.1 |
| [Release notes v0.2.0](docs/RELEASE_NOTES_v0.2.0.md) | What's new in v0.2.0 |
| [Release notes v0.1.0](docs/RELEASE_NOTES_v0.1.0.md) | First release (debug build) |

---

## Privacy

Inference is fully on-device. Network access includes Hugging Face model browsing/downloads and GitHub
release checks (on request or at launch only if you opt in), plus the optional API server while you manually start
it. The API uses plain HTTP, requires a bearer key, and is not integrated with Tailscale Funnel; do not expose it
to the Internet. A download you start can continue in the background through a foreground service. There is no
telemetry, analytics or automatic crash-report upload. Crash
reports are stored locally and leave the phone only if you choose to copy them out. Chats, settings and models stay
in app-private storage (`android:allowBackup="false"`).

---

## Contributing

* **Bug reports and feature requests:** open an issue on
  [GitHub Issues](https://github.com/notsogood1/EdgeDeck/issues).
* **Device results are the most useful contribution right now.** If you have a Pixel 10, follow
  [Pixel 10 install](docs/PIXEL10_INSTALL.md) and attach the outputs it asks for.
* **Pull requests:** keep the project rules: LiteRT-LM is the only inference path, nothing is faked, the main
  backend is never silently changed, and the UI stays monochrome.

## License

EdgeDeck is licensed under the **Mozilla Public License 2.0**; see [LICENSE](LICENSE). MPL-2.0 is a file-level
copyleft: modified versions of EdgeDeck's source files must stay under MPL-2.0, while EdgeDeck can be combined with
code under other licenses.

The current source uses LiteRT, LiteRT-LM, Google Tensor dispatch and Jetpack/Kotlin libraries (Apache-2.0),
plus Google Play Core / Play services components (Google's SDK terms). The published v0.5.5 APK predates the
Qualcomm/S26 removal and retains its historical third-party notices. See [Third-party notices](THIRD_PARTY_NOTICES.md).
No model is bundled. The official Gemma 4 E2B bundle is Apache-2.0
according to its model card.
