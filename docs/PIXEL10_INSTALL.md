# Pixel 10 and Galaxy S26 install

[← Back to README](../README.md)

Step-by-step ADB install of the EdgeDeck v0.4.0 release APK on a Pixel 10, plus how to check whether the
Tensor G5 TPU/NPU actually runs and what to send back. The same APK runs on the US Galaxy S26
(Snapdragon 8 Elite Gen 5, SM8850): see [Galaxy S26 (Snapdragon)](#10-galaxy-s26-snapdragon) at the end.

> [!IMPORTANT]
> Nothing here has been run on a physical Pixel 10 yet. The commands are what to run; record the output.

| | |
| :--- | :--- |
| **Package** | `com.edgedeck.app` (release-signed) |
| **Activity** | `com.edgedeck.app/.MainActivity` |
| **App log tag** | `EdgeDeckInference` |
| **APK** | Release asset on [GitHub Releases](https://github.com/notsogood1/EdgeDeck/releases/latest); see [release notes](RELEASE_NOTES_v0.2.0.md) for the file name and SHA-256 |

---

## 1. Device

```bash
# Enable Developer options > USB debugging on the phone, connect USB, accept the RSA prompt.
adb devices -l                                   # expect model:Pixel_10 (or similar)
adb shell getprop ro.product.model               # e.g. "Pixel 10"
adb shell getprop ro.soc.manufacturer            # read, don't assume (Google)
adb shell getprop ro.soc.model                   # the SoC string EdgeDeck compares with the model's target SoC
adb shell getprop ro.build.version.sdk           # >= 31 required
adb shell getprop ro.product.cpu.abi             # arm64-v8a
adb shell ls -l /vendor/lib64/libedgetpu_litert.so /vendor/lib64/libOpenCL.so
```

EdgeDeck shows the same values (`Build.SOC_MANUFACTURER` / `Build.SOC_MODEL`) on Home > Device. The model's
target SoC (`Tensor_G5`) is compared after normalisation, never hardcoded.

---

## 2. Install and launch

Set `APK` to the release asset you downloaded, and check its SHA-256 against the release notes first.



```bash
APK=~/Downloads/EdgeDeck-v0.4.0.apk              # the release asset's file name
sha256sum "$APK"                                 # must match RELEASE_NOTES_v0.4.0.md
adb install -r "$APK"
adb shell am start -n com.edgedeck.app/.MainActivity
adb shell pm dump com.edgedeck.app | grep -i nativeLibraryDir
# Dispatch lib must be extracted: <nativeLibraryDir>/libLiteRtDispatch_GoogleTensor.so
```

The release build is not debuggable, so `run-as` does not work for it. Steps that read app-private files (section 6)
need the debug build (`com.edgedeck.app.debug`, built with `./gradlew assembleDebug`); see the note there.

> [!NOTE]
> **v0.1.0 users:** the v0.1.0 debug build (`com.edgedeck.app.debug`) cannot be updated in place to
> `com.edgedeck.app`. Install the release APK once; both apps can stay installed side by side. Their data is
> separate. Later release builds install over it in place (same key); Settings > Updates tells you when one exists.

---

## 3. Model

Either download in the app, or push the file and import it.

**In the app:** Library > Hugging Face browser > `litert-community/gemma-4-E2B-it-litert-lm` >
`gemma-4-E2B-it_Google_Tensor_G5.litertlm` > Download. Wait for the download and SHA-256 check, then the import.

**From a computer:**

```bash
# Official Tensor_G5 bundle (3,206,299,658 bytes, sha256 72d05606...2984191), used as-is.
adb push gemma-4-E2B-it_Google_Tensor_G5.litertlm /sdcard/Download/
# Optional CPU/GPU model: gemma-4-E2B-it.litertlm from the same repository
```

In the app: Library > Import > pick the file. Wait for Copying → Verifying → Inspecting → Done.

**Check the card:** model type LLM, supported backends, NPU brand `GOOGLE_TENSOR`, target SoC `Tensor_G5` and
**where the SoC came from** (ModelInfo, `LiteRtStamp` build stamp, or filename fallback), verdict per backend.

---

## 4. Logs (start before loading)

```bash
adb logcat -c
adb logcat -v time EdgeDeckInference:V litert:V LiteRt:V tflite:V '*:S' | tee edgedeck-logcat.txt
# Broader if the tags differ on device:
adb logcat -v time | grep -i -E "edgedeck|litert|dispatch|google_?tensor|edgetpu|npu|tpu" | tee edgedeck-npu.txt
```

---

## 5. TPU run (NPU backend, no fallback)

| Step | Action | Expected |
| :---: | :--- | :--- |
| 1 | Settings: keep "Runtime benchmark telemetry" and "Tensor TPU telemetry hooks" on | Hooks apply at the next load; restart the app if they were toggled after an NPU load |
| 2 | Library > the Tensor_G5 model > Load… > **TPU / NPU (Tensor)** | Success: Home shows NPU = *Initialized*. Failure: *Error* with the runtime message; nothing else is tried |
| 3 | Chat > New chat > send a prompt | Tokens stream; Stop stops |
| 4 | Home / Performance | NPU advances to *Inference active* → *Telemetry confirmed* (runtime BenchmarkInfo with decode tokens). TPU hook metrics, if read, are quoted in the telemetry evidence |
| 5 | Chat > quick model switcher: switch to another model and back | Each model loads with its own remembered backend, parameters and system prompt |

---

## 6. Telemetry collection

TPU hook dumps are written by the Google Tensor dispatch library, if it honours the in-app environment variable.
Reading them needs `run-as`, so use the **debug build** for this step:

```bash
PKG=com.edgedeck.app.debug
adb shell run-as $PKG ls -l files/tensor_hooks/
adb shell run-as $PKG cat files/tensor_hooks/hook_args.textproto
adb shell run-as $PKG cat files/tensor_hooks/tile_time.txt   # "Average TPU tile time (us): N"
adb shell run-as $PKG cat files/tensor_hooks/power.txt       # "Average TPU Energy consumed per inference(uJ): N"
adb shell dumpsys thermalservice | head -30
adb shell dumpsys meminfo com.edgedeck.app | head -40       # or $PKG for the debug build
```

With the release build, the same values appear in the app (Performance screen and the NPU telemetry evidence) when
they are read. If `tile_time.txt` / `power.txt` never appear, app-level hooks are not honoured: TPU tile time and
energy stay *Unavailable*, and that is the correct result.

---

## 7. Distinguishing CPU / GPU / TPU

Run the same prompt three times, explicitly choosing CPU, GPU, then TPU/NPU (separate loads):

| Check | Expected |
| :--- | :--- |
| Home backend panel | Exactly one *Initialized* backend; the others say why they are not |
| Performance history | Backend per record (decode tok/s, TTFT) |
| TPU hook dumps / values | Only NPU runs can produce `files/tensor_hooks/*` and TPU tile/energy values |
| logcat | NPU loads show the dispatch library loaded from `nativeLibraryDir`; CPU/GPU loads must not |
| No-fallback test | Load the Tensor_G5 model on NPU with the dispatch lib unavailable (e.g. a non-Tensor phone or emulator): NPU = *Error*, CPU/GPU untouched |

---

## 8. Optional: in-app update check

Settings > Check for updates. With v0.3.0 being the latest release, EdgeDeck should report that it is up to date;
when a newer release exists it shows its SHA-256 and an **Open release page** button (EdgeDeck never downloads or
installs APKs itself). No network request should happen unless you start the check or opted in to checks on start.

> **Play Protect:** v0.2.0 was blocked as "Harmful app" on a Pixel. If v0.2.1 is flagged too, note the exact
> wording; "More details → Install anyway" or a Play Protect appeal are the options.

---

## 9. Report back

Attach:

- `adb shell getprop ro.soc.model`
- Screenshots of the Library card (target SoC and its source), the Home backend panel and Performance
- `edgedeck-logcat.txt`
- The `files/tensor_hooks` listing (debug build)

Open an issue on [GitHub Issues](https://github.com/notsogood1/EdgeDeck/issues) with these attached.

## 10. Galaxy S26 (Snapdragon)

The same `EdgeDeck-v0.4.0.apk` installs on the US Galaxy S26/S26+/S26 Ultra (`adb install -r`). Nothing on an
S26 has been tested yet.

```bash
adb shell getprop ro.soc.manufacturer      # expected QTI (unverified)
adb shell getprop ro.soc.model             # expected SM8850 or a variant such as SM8850-AC (unverified)
adb shell ls -l /vendor/lib64/libcdsprpc.so
```

1. **Home → Device** should show the SoC as Snapdragon 8 Elite Gen 5 with **NPU: Hexagon V81**, and the NPU row as
   **NPU (Hexagon)**. *Available* lists any missing piece by name (Qualcomm dispatch, `libQnnHtp.so`,
   `libQnnSystem.so`, `libQnnHtpV81Stub.so`/`Skel.so`, `libcdsprpc.so`).
2. **NPU model:** Library → Hugging Face → `litert-community/Gemma3-1B-IT` → `Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm`
   (693 MB; the file row should say "matches this device"). Bundles for `sm8750`/`sm8650`/`sm8550` are for other
   Hexagon generations and will be marked incompatible for the NPU.
3. Load it on **NPU (Hexagon)** and chat. On failure the NPU row shows *Error* with the runtime message; nothing
   falls back to CPU/GPU.
4. **GPU (Adreno) / CPU:** load a generic model (e.g. `gemma-4-E2B-it.litertlm`, or
   `Qwen3.5-4B_mixed_int4_gpu_composite_v0200.litertlm` for the GPU) and pick the backend explicitly.

```bash
adb logcat -v time | grep -i -E "edgedeck|litert|qnn|htp|dsp|adsp|cdsp|fastrpc" | tee edgedeck-s26.txt
```

EdgeDeck sets `ADSP_LIBRARY_PATH` to the app's native library dir (plus the vendor DSP paths) before an NPU load on
Snapdragon; the value is logged under the `EdgeDeckInference` tag.

---

## 11. Images, audio and Live mode (v0.4.0)

1. Import a model whose card in the Library lists **Vision** and/or **Audio** (e.g. the official
   `gemma-4-E2B-it_Google_Tensor_G5.litertlm`, whose bundle has vision and audio encoder sections). The evidence line
   says whether support came from `ModelInfo` or from the bundle sections.
2. Load it, open Chat: the photo / camera / mic buttons appear only for the modalities the model has.
3. Send a photo with a question, then a short voice clip. On failure the real error is shown (e.g. an encoder backend
   that does not initialize — change Settings → Vision/Audio backend and reload).
4. Tap the **Live** (waveform) button in Chat: allow camera and microphone, talk, pause — the reply is spoken.
   Talk over it to interrupt (barge-in). Logcat tag `EdgeDeckInference` shows the encoder backends used.

---

[← Back to README](../README.md)
