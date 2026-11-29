# Known limitations

[← Back to README](../README.md)

What is unverified in EdgeDeck v0.5.4, what is limited by design, and what to expect from the build host.

---

## Not verified on device

| Area | Limitation |
| :--- | :--- |
| **On-device testing** | None of any kind. The APK was built and unit-tested on a Raspberry Pi; it has not been installed on a phone |
| **Tensor G5 TPU/NPU path** | Wiring: `Backend.NPU(nativeLibraryDir)` → `libLiteRt` 2.4.1 → `libLiteRtDispatch_GoogleTensor.so` 2.4.1 (extracted, `useLegacyPackaging`) → vendor `libedgetpu_litert.so`. v0.4.1–v0.4.3 failed on a Pixel 10 because LiteRT loaded `libLiteRtDispatch_Qualcomm.so` (both dispatch libraries ship in the one APK, and LiteRT takes the first it finds; confirmed by the v0.4.3 on-device diagnostics, [#1](https://github.com/notsogood1/EdgeDeck/issues/1)). From v0.4.4 `Backend.NPU` gets a per-SoC directory (`filesDir/litert_dispatch/<vendor>/`) of symlinks to only the matching dispatch library. Whether the Tensor NPU then initializes is unverified until retested |
| **In-app TPU hook telemetry** | **Unverified.** TPU tile time and energy come from the Google Tensor dispatch hooks (`LITERT_VENDOR_HOOK_ARGS`), which Google documents only for CLI tools. EdgeDeck sets the variable in-process before an NPU load and parses the dump files if they appear. If the dispatch library ignores it in an app, those metrics stay *Unavailable* |
| **Hook setting changes** | The dispatch library may read `LITERT_VENDOR_HOOK_ARGS` once per process; toggling the setting may need an app restart |
| **GPU availability** | Inferred from `libOpenCL.so` on vendor paths; the real GPU init result is only known after a load |
| **SoC string** | `Build.SOC_MODEL` on a Pixel 10 is compared (normalized) with the bundle's `Tensor_G5`; the actual string reported by the phone has not been observed |
| **`LiteRtStamp` fallback** | Reading the bundle's build stamp has not been exercised on a device, and not every published bundle may carry one. The filename fallback is a guess by nature and is labelled as such |
| **CPU/GPU on the Tensor_G5 bundle** | Whatever `ModelInfo.supportedBackends` reports after import; not tested |
| **Hugging Face and update flows** | Not exercised end to end on a phone |
| **Snapdragon / Galaxy S26 (v0.3.0)** | Not tested on an S26. Unverified: the exact `Build.SOC_MANUFACTURER`/`SOC_MODEL` strings (EdgeDeck accepts "QTI"/"Qualcomm" and `SM8850` incl. "-Ax" variant suffixes), that the app can open `/vendor/lib64/libcdsprpc.so`, that the bundled QNN runtime loads from the app with `ADSP_LIBRARY_PATH` set to the app's native library dir, and NPU execution of the published `Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm`. Adreno GPU/CPU use the same paths as on the Pixel |
| **Images / audio (v0.4.0)** | Not tested on a phone. Whether a given bundle's vision/audio encoders initialize on the chosen encoder backend (default vision GPU, audio CPU), and whether the runtime accepts an empty text part before media (sent when the user types nothing), is unverified |
| **Live mode (v0.4.0)** | Not tested on a phone. Turn detection is a simple energy-based voice detector; replies are spoken by the phone's TextToSpeech engine (EdgeDeck prefers an offline voice and shows which is used; the engine itself decides whether a non-offline voice uses the network). Barge-in can be triggered by speaker echo on devices without echo cancellation |
| **Background work (v0.5.0)** | Not tested on a phone. Downloads, imports and replies run in the app process; a foreground service (dataSync for downloads/imports, specialUse for a reply) keeps it alive, with a partial wake lock and a Wi-Fi lock during downloads. Android 15+ limits dataSync services to about 6 h a day: EdgeDeck then pauses downloads (partial kept). If the process is killed anyway, a partial download can be resumed from the Library; an interrupted import or reply cannot and must be restarted. Without the notification permission (Android 13+) the work still runs, but its notification is hidden |
| **Crash log (v0.5.0)** | Java/Kotlin crashes are saved with the stack trace. Native crashes, ANRs and in-use kills come from Android's exit records on the next start; for native crashes only the readable strings of the tombstone are shown (signal, abort message, symbols), not a symbolized backtrace |
| **Web (GPU Artisan) builds** | Files like `gemma-4-E4B-it-gpu.litertlm` are the LiteRT-LM.js / WebGPU build (`tf_lite_artisan_text_decoder`). LiteRT-LM 0.20.0 runs them through its GPU_ARTISAN executor on Android, which produced garbled replies on a Pixel 10 ([#13](https://github.com/notsogood1/EdgeDeck/issues/13)). EdgeDeck warns and does not block the GPU load; use the standard file instead |
| **Audio encoder backend** | Since v0.5.4 the audio encoder runs on CPU, or on NPU only for an NPU-compiled audio section; GPU is not used. LiteRT-LM failed to build the audio encoder on the GPU when a conversation started (LFM3-Omni-2B on a Pixel 10, [#14](https://github.com/notsogood1/EdgeDeck/issues/14)) |
| **Qualcomm NPU models** | Only bundles AOT-compiled for the device's exact SoC run on its NPU (SM8850 for the US S26); SM8750/SM8650/SM8550 bundles are for other Hexagon generations |

---

## Network and updates

| Topic | Limitation |
| :--- | :--- |
| **Background permissions (v0.5.0)** | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_SPECIAL_USE`, `WAKE_LOCK` and `POST_NOTIFICATIONS` are declared for the background work service. v0.2.1 had removed `WAKE_LOCK` and the foreground-service permissions while slimming the manifest after the Play Protect flag (which was caused by in-app installation, still absent). Whether Play Protect reacts to them is untested |
| **`INTERNET` permission** | Present from v0.2.0, used only for user-initiated actions: Hugging Face browse/download and the GitHub Releases update check (or a check on start, if the user opts in). No telemetry, analytics or background traffic, but the permission itself is granted at install like for any Android app |
| **Signing key continuity** | In-place updates require every future release to be signed with the same release key as v0.2.0. If that key were lost, users would have to uninstall and reinstall (losing app data). Android itself refuses an update signed with a different key |
| **v0.1.0 → v0.2.0** | v0.1.0 was a debug build (`com.edgedeck.app.debug`, debug key). It cannot update in place to `com.edgedeck.app`; a one-time install of the release build is needed. The apps coexist and do not share data, so models must be imported again |
| **Updates are manual** | From v0.2.1 EdgeDeck only checks for a newer release and opens its GitHub page; download the APK in the browser, compare the SHA-256 shown in the app, and install it with Android's installer. v0.2.0 (which could install updates itself) was flagged "Harmful app blocked" by Google Play Protect on a Pixel; whether v0.2.1 passes is untested |
| **Downloads need space** | A Hugging Face download needs room for the file plus 64 MiB headroom in app storage |

---

## By design

| Topic | Behaviour |
| :--- | :--- |
| **Telemetry confirmed ≠ TPU proof** | LiteRT-LM exposes no per-op delegate placement. *Telemetry confirmed* means the runtime returned BenchmarkInfo for a generation on an engine initialized with that backend; for NPU this alone is not called TPU proof. v0.2.0 has no higher ladder level |
| **No automatic backend fallback** | A failed NPU/GPU init is shown as *Error*; the user picks another backend. The Chat quick switcher uses the model's remembered backend and does not fall back either |
| **No bundled model** | The official Gemma 4 E2B Tensor_G5 bundle must be imported (3.2 GB; needs about 3.3 GB free for the app-private copy) |
| **One engine at a time** | One loaded model; switching chats or models rebuilds the native conversation from stored history (re-prefill) |
| **Settings** | Limited to options LiteRT-LM 0.20.0 accepts |
| **NPU: no context or precision override** | On the NPU, `maxNumTokens` and `activationDataType` are not passed; the bundle's compiled context sizes and precision are used. Settings hides both while the preferred backend is NPU (a model loaded on NPU from the Library with another preferred backend also ignores them) |
| **NPU load retries** | When NPU engine creation fails, EdgeDeck retries with the text decoder still on the NPU: encoders on vision GPU / audio CPU, then text only. A fallback is never silent: a dialog after the load, plus Home, Backend status and the chat, show what changed and the original error, and image/mic buttons are disabled for a text-only load. The main backend is never switched. Diagnostics read only EdgeDeck's own log |
| **Dispatch library is process-wide** | LiteRT keeps the first dispatch library it loads for the life of the process |
| **NPU encoders** | A vision/audio encoder runs on the NPU only if its section in the model file carries `DISPATCH_OP` (AOT-compiled). Otherwise an NPU choice uses LiteRT-LM's default (vision GPU, audio CPU), shown on Home after the load. Models imported before v0.4.2 are re-inspected once at app start; a load started before that finishes uses the old inspection |
| **KV-cache quantization** | Not a runtime option in LiteRT-LM 0.20.0: the KV-cache element type lives in the model's prefill/decode signatures and is chosen at conversion (e.g. the official Tensor_G5 Gemma 4 E2B bundle is INT8). EdgeDeck shows it per model; "Activation precision" (`activationDataType`) is a different setting |

---

## Build host

| Topic | Limitation |
| :--- | :--- |
| **aapt2** | A native build from AOSP `android-17.0.0_r1` (version 2.20) via `android.aapt2FromMavenOverride`, not Google's Maven binary (see [aapt2 on ARM64](AAPT2_ARM64.md)). AGP prints an "experimental option" warning for it |
| **Build time** | On a Raspberry Pi 4, a clean build takes about 12 min; a from-source aapt2 about 1.5–2 h |
| **APK size** | Larger from v0.3.0: Qualcomm QNN runtime (HTP + Hexagon V73–V81) is bundled alongside LiteRT, the GPU accelerator, LiteRT-LM JNI and both NPU dispatch libraries; unminified |
| **`androidx.work`** | Pulled in transitively by `litert-api`; its permissions are removed from the manifest. Its components remain declared but unused |

---

## Data

| Topic | Behaviour |
| :--- | :--- |
| **Compatibility reports** | Computed when the Library is shown, not persisted |
| **Corrupt metadata** | Replaced with an empty default; model files on disk are re-adopted at the next start as "Recovered model"; partial imports are deleted |
| **Performance log** | Keeps the newest 500 records |

[← Back to README](../README.md)
