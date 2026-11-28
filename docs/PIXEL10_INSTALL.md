# Pixel 10 install & TPU verification (ADB)

Nothing here has been run on a physical Pixel 10 yet. The commands are what to run; record the output.
Package: `com.edgedeck.app.debug` · Activity: `com.edgedeck.app/.MainActivity` · App log tag: `EdgeDeckInference`.

## 1. Device
```bash
# Enable Developer options > USB debugging on the phone, connect USB, accept the RSA prompt.
adb devices -l                                   # expect model:Pixel_10 (or similar)
adb shell getprop ro.product.model               # e.g. "Pixel 10"
adb shell getprop ro.soc.manufacturer            # read, don't assume (Google)
adb shell getprop ro.soc.model                   # the SoC string EdgeDeck compares with the model's NPU SoC
adb shell getprop ro.build.version.sdk           # >= 31 required
adb shell getprop ro.product.cpu.abi             # arm64-v8a
adb shell ls -l /vendor/lib64/libedgetpu_litert.so /vendor/lib64/libOpenCL.so
```
EdgeDeck shows the same values (Build.SOC_MANUFACTURER / Build.SOC_MODEL) on Home > Device; the
model's target SoC (`Tensor_G5`) is compared after normalisation, never hardcoded.

## 2. Install & launch
```bash
adb install -r ~/edgedeck/EdgeDeck-debug.apk
adb shell am start -n com.edgedeck.app.debug/com.edgedeck.app.MainActivity
adb shell run-as com.edgedeck.app.debug ls lib/ 2>/dev/null; \
adb shell pm dump com.edgedeck.app.debug | grep -i nativeLibraryDir
# Dispatch lib must be extracted: <nativeLibraryDir>/libLiteRtDispatch_GoogleTensor.so
```

## 3. Model
```bash
# Official Tensor_G5 bundle (3,206,299,658 bytes, sha256 72d05606...2984191), used as-is.
adb push ~/edgedeck/inspect/gemma-4-E2B-it_Google_Tensor_G5.litertlm /sdcard/Download/
# Optional CPU/GPU model: gemma-4-E2B-it.litertlm from litert-community/gemma-4-E2B-it-litert-lm
```
In the app: Library > Import > pick the file. Wait for Copying → Verifying → Inspecting → Done.
Check the card: model type LLM, supported backends, NPU brand GOOGLE_TENSOR, SoC `Tensor_G5`, verdict per backend.

## 4. Logs (start before loading)
```bash
adb logcat -c
adb logcat -v time EdgeDeckInference:V litert:V LiteRt:V tflite:V '*:S' | tee edgedeck-logcat.txt
# Broader if the tags differ on device:
adb logcat -v time | grep -i -E "edgedeck|litert|dispatch|google_?tensor|edgetpu|npu|tpu" | tee edgedeck-npu.txt
```

## 5. TPU run (NPU backend, no fallback)
1. Settings: keep "Runtime benchmark telemetry" and "Tensor TPU telemetry hooks" on (hooks apply at next load; restart the app if they were toggled after an NPU load).
2. Library > the Tensor_G5 model > Load… > **TPU / NPU (Tensor)**.
   - Success: Home shows NPU = *Initialized*. Failure: *Error* with the runtime message; nothing else is tried.
3. Chat > New chat > send a prompt. Tokens must stream; Stop must stop.
4. Home / Performance: NPU state should advance to *Inference active* → *Telemetry confirmed*
   (runtime BenchmarkInfo with decode tokens) → *Physically verified* only if TPU hook metrics were also read.

## 6. Telemetry collection
```bash
# TPU hook dumps written by the Google Tensor dispatch library (if it honours the in-app env var):
adb shell run-as com.edgedeck.app.debug ls -l files/tensor_hooks/
adb shell run-as com.edgedeck.app.debug cat files/tensor_hooks/hook_args.textproto
adb shell run-as com.edgedeck.app.debug cat files/tensor_hooks/tile_time.txt   # "Average TPU tile time (us): N"
adb shell run-as com.edgedeck.app.debug cat files/tensor_hooks/power.txt       # "Average TPU Energy consumed per inference(uJ): N"
adb shell dumpsys thermalservice | head -30
adb shell dumpsys meminfo com.edgedeck.app.debug | head -40
```
If `tile_time.txt` / `power.txt` never appear, app-level hooks are not honoured: TPU tile time and energy
stay "Unavailable", NPU cannot reach *Physically verified*, and that is the correct result.

## 7. Distinguishing CPU / GPU / TPU
Load the same prompt three times, explicitly choosing CPU, GPU, then TPU/NPU (separate loads):
- Home shows exactly one *Initialized* backend; the others say why they are not.
- Performance history lists the backend per record (decode tok/s, TTFT).
- Only NPU runs can produce `files/tensor_hooks/*` dumps and TPU tile/energy values.
- logcat for NPU should show the dispatch library being loaded from nativeLibraryDir; CPU/GPU loads must not.
- Test no-fallback: load the Tensor_G5 model on NPU with the dispatch lib unavailable (e.g. on a non-Tensor phone or emulator): expect NPU = *Error*, CPU/GPU untouched.

## 8. Report back
Attach: `adb shell getprop ro.soc.model`, the Home backend panel screenshot, Performance screenshot,
`edgedeck-logcat.txt`, and the `files/tensor_hooks` listing.
