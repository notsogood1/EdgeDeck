# Known limitations

[← Back to README](../README.md)

The published v0.5.5 APK remains the historical baseline. The current working tree removes the old Qualcomm/S26 runtime and adds an experimental API-server draft; these edits have not been compiled or device-tested.

---

## Not verified on device

| Area | Limitation |
| :--- | :--- |
| **On-device testing** | None of any kind. The APK was built and unit-tested on a Raspberry Pi; it has not been installed on a phone |
| **Tensor G5 TPU/NPU path** | Current source bundles the Google Tensor dispatch 2.4.1 only and builds `filesDir/litert_dispatch/google_tensor/` with its dispatch/plugin symlinks before an NPU load. The path had a dispatch-selection failure in earlier releases ([#1](https://github.com/notsogood1/EdgeDeck/issues/1)); the current source cleanup has not been built, and Pixel 10 NPU execution remains unverified |
| **In-app TPU hook telemetry** | **Unverified.** TPU tile time and energy come from the Google Tensor dispatch hooks (`LITERT_VENDOR_HOOK_ARGS`), which Google documents only for CLI tools. EdgeDeck sets the variable in-process before an NPU load and parses the dump files if they appear. If the dispatch library ignores it in an app, those metrics stay *Unavailable* |
| **Hook setting changes** | The dispatch library may read `LITERT_VENDOR_HOOK_ARGS` once per process; toggling the setting may need an app restart |
| **GPU availability** | Inferred from `libOpenCL.so` on vendor paths; the real GPU init result is only known after a load |
| **SoC string** | `Build.SOC_MODEL` on a Pixel 10 is compared (normalized) with the bundle's `Tensor_G5`; the actual string reported by the phone has not been observed |
| **`LiteRtStamp` fallback** | Reading the bundle's build stamp has not been exercised on a device, and not every published bundle may carry one. The filename fallback is a guess by nature and is labelled as such |
| **CPU/GPU on the Tensor_G5 bundle** | Whatever `ModelInfo.supportedBackends` reports after import; not tested |
| **Hugging Face and update flows** | Not exercised end to end on a phone |

| **Images / audio (v0.4.0)** | Not tested on a phone. Whether a given bundle's vision/audio encoders initialize on the chosen encoder backend (default vision GPU, audio CPU), and whether the runtime accepts an empty text part before media (sent when the user types nothing), is unverified |
| **Live mode (v0.4.0)** | Not tested on a phone. Turn detection is a simple energy-based voice detector; replies are spoken by the phone's TextToSpeech engine, only with a voice that reports it works offline (since v0.5.5; without one, replies are text only). Barge-in can be triggered by speaker echo on devices without echo cancellation |
| **Background work (v0.5.0)** | Not tested on a phone. Downloads, imports and replies run in the app process; a foreground service (dataSync for downloads/imports, specialUse for a reply) keeps it alive, with a partial wake lock and a Wi-Fi lock during downloads. Android 15+ limits dataSync services to about 6 h a day: EdgeDeck then pauses downloads (partial kept). If the process is killed anyway, a partial download can be resumed from the Library; an interrupted import or reply cannot and must be restarted. Without the notification permission (Android 13+) the work still runs, but its notification is hidden |
| **Crash log (v0.5.0)** | Java/Kotlin crashes are saved with the stack trace. Native crashes, ANRs and in-use kills come from Android's exit records on the next start; for native crashes only the readable strings of the tombstone are shown (signal, abort message, symbols), not a symbolized backtrace |
| **Web (GPU Artisan) builds** | Files like `gemma-4-E4B-it-gpu.litertlm` are the LiteRT-LM.js / WebGPU build (`tf_lite_artisan_text_decoder`). LiteRT-LM 0.20.0 runs them through its GPU_ARTISAN executor on Android, which produced garbled replies on a Pixel 10 ([#13](https://github.com/notsogood1/EdgeDeck/issues/13)). EdgeDeck warns and does not block the GPU load; use the standard file instead |
| **Audio encoder backend** | Since v0.5.4 the audio encoder runs on CPU, or on NPU only for an NPU-compiled audio section; GPU is not used. LiteRT-LM failed to build the audio encoder on the GPU when a conversation started (LFM3-Omni-2B on a Pixel 10, [#14](https://github.com/notsogood1/EdgeDeck/issues/14)) |
| **OpenAI-compatible API server** | Experimental source draft only. It has not been compiled, run on Android, or tested with clients. It binds plain HTTP on all IPv4 interfaces; reachability over LAN/VPN is unverified, and it provides neither TLS nor Funnel integration; see [API server](API_SERVER.md) |

---

## Network and updates

| Topic | Limitation |
| :--- | :--- |
| **Background permissions (v0.5.0)** | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_SPECIAL_USE`, `WAKE_LOCK` and `POST_NOTIFICATIONS` are declared for the background work service. v0.2.1 had removed `WAKE_LOCK` and the foreground-service permissions while slimming the manifest after the Play Protect flag (which was caused by in-app installation, still absent). Whether Play Protect reacts to them is untested |
| **`INTERNET` permission** | Used for Hugging Face browse/download, GitHub Releases checks (on request, or at launch if the user opted in), and the optional API server only while manually started. The API listener uses plain HTTP and is not safe to expose to the Internet. No telemetry, analytics or automatic crash-report upload |
| **Signing key continuity** | In-place updates require every future release to be signed with the same release key as v0.2.0. If that key were lost, users would have to uninstall and reinstall (losing app data). Android itself refuses an update signed with a different key |
| **v0.1.0 → v0.2.0** | v0.1.0 was a debug build (`com.edgedeck.app.debug`, debug key). It cannot update in place to `com.edgedeck.app`; a one-time install of the release build is needed. The apps coexist and do not share data, so models must be imported again |
| **Updates are manual** | From v0.2.1 EdgeDeck only checks for a newer release and opens its GitHub page; download the APK in the browser, compare the SHA-256 shown in the app, and install it with Android's installer. v0.2.0 (which could install updates itself) was flagged "Harmful app blocked" by Google Play Protect on a Pixel; whether v0.2.1 passes is untested |
| **Downloads need space** | A Hugging Face download needs room for the file plus 64 MiB headroom in app storage |
| **Tailscale Funnel** | No supported Android-to-Funnel path has been established. Tailscale issue [#17071](https://github.com/tailscale/tailscale/issues/17071) requests Android Funnel support; [#21719](https://github.com/tailscale/tailscale/issues/21719) reports Android `tsnet.ListenFunnel` TLS failures. EdgeDeck has no Funnel integration; do not expose its HTTP listener to the Internet |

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
| **APK size** | The published v0.5.5 APK includes older multi-vendor NPU artifacts. The current source removes the Qualcomm dispatch and QNN runtime; a new APK size has not been measured |
| **`androidx.work`** | Pulled in transitively by `litert-api`; its permissions are removed from the manifest. Its components remain declared but unused |

---

## Data

| Topic | Behaviour |
| :--- | :--- |
| **Compatibility reports** | Computed when the Library is shown, not persisted |
| **Corrupt metadata** | Replaced with an empty default; model files on disk are re-adopted at the next start as "Recovered model"; partial imports are deleted |
| **Performance log** | Keeps the newest 500 records |

[← Back to README](../README.md)
