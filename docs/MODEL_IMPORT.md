# Model import

[← Back to README](../README.md)

How a `.litertlm` model gets into EdgeDeck: the two ways in (Hugging Face download or the Android file
picker), the import pipeline both share, inspection, compatibility verdicts and recovery.

> [!IMPORTANT]
> Nothing here has been tested on a Pixel 10. Model facts below come from the model card, the Google
> Tensor SDK v2.2 list and `litert-lm-peek`, not from running the model in EdgeDeck.

---

## Recommended model

EdgeDeck ships no model. From the Hugging Face repository
[`litert-community/gemma-4-E2B-it-litert-lm`](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm):

| File | Size (bytes) | Use |
| :--- | ---: | :--- |
| `gemma-4-E2B-it_Google_Tensor_G5.litertlm` | 3,206,299,658 | NPU on Tensor G5 (Pixel 10) |
| `gemma-4-E2B-it.litertlm` | 2,588,147,712 | CPU / GPU on Android |
| `gemma-4-E2B-it-gpu.litertlm` | — | Web-optimized per the model card; not the Android CPU/GPU file |

Tensor G5 bundle details:

| Property | Value |
| :--- | :--- |
| SHA-256 | `72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191` |
| License | Apache-2.0 (per the model card) |
| Google Tensor SDK v2.2 | Listed as Gemma4 E2B, "W8A8 or W2A8", for `Tensor_G5` |
| `litert-lm-peek` | Container v1.8.0, 15 sections, `llm_npu_executor_metadata` with all four NPU flags true, `DISPATCH_OP` + `Tensor_G5` in the prefill/decode section |
| Compilation | AOT-compiled for the Tensor G5 NPU. Whether it also supports CPU/GPU is shown by `ModelInfo.supportedBackends` after import. **Unverified** on device |

Use it as downloaded; EdgeDeck never modifies model files.

---

## Path A: Hugging Face browser (v0.2.0)

The Library screen includes a Hugging Face model browser. Network access happens only while you use it.

1. **Search** the Hub for LiteRT-LM models. Results are listed and sortable like Hugging Face's own model
   list, with **name, author, downloads, likes, size and files**.
2. **Pick a `.litertlm` file** from a repository. For the Pixel 10, choose
   `gemma-4-E2B-it_Google_Tensor_G5.litertlm` from `litert-community/gemma-4-E2B-it-litert-lm`.
3. **Download.** The download is **resumable**: an interrupted or cancelled download continues from the bytes
   already on disk instead of starting over.
4. **Verify.** The finished file's SHA-256 is compared with the SHA-256 Hugging Face publishes for that file.
   A mismatch is reported and the file is not imported.
5. **Import.** The verified file goes through the same pipeline as a picked file (below): verification,
   duplicate check, inspection and save.

Free space for the download plus the 64 MiB headroom is required, as for any import.

---

## Path B: file picker

### 1. Put the file on the phone

```bash
adb push gemma-4-E2B-it_Google_Tensor_G5.litertlm /sdcard/Download/
```

Any location the system file picker can open works (Downloads, a USB drive, a cloud provider's offline file).

### 2. Import from the Library screen

The picker is `ActivityResultContracts.OpenDocument` with MIME types `application/octet-stream` and `*/*`.
The flow is `LibraryViewModel.startImport` → `DataStoreModelLibraryRepository.import` → `ModelImporter`
(`data/src/main/kotlin/com/edgedeck/data/library/ModelImporter.kt`).

---

## Import pipeline

| Step | State | What happens |
| :---: | :--- | :--- |
| 1 | — | **Name check:** the display name must end in `.litertlm` (case-insensitive). An unreadable name fails |
| 2 | — | **Free space:** if the size is known, require `size + 64 MiB <= StatFs(filesDir).availableBytes` |
| 3 | `Copying(bytes, total)` | **Copy** in 1 MiB chunks to `filesDir/models/<uuid>.litertlm.part`, updating SHA-256 as it goes, then `flush()` + `fd.sync()`. Progress every 4 MiB or 200 ms |
| 4 | — | **Rename** `.part` → `<uuid>.litertlm` |
| 5 | `Verifying` | **Verify:** file is non-empty, on-disk length equals bytes copied, and bytes copied equal the reported size (when known) |
| 6 | — | **Duplicate check:** same SHA-256 already in the library fails with "already imported as ..." |
| 7 | `Inspecting` | **Inspect:** `LiteRtModelInspector` reads `ModelInfo.from(path)` (no engine load). A failure is **not fatal**: the entry is saved with `inspection = null` and `inspectionError` set |
| 8 | `Done(entry)` | **Save** to `library.json` atomically; the duplicate check is repeated inside the update |

**Cancel:** `LibraryViewModel.cancelImport()` cancels the job; the copy loop stops at the next chunk. Unless the
entry was saved, the `.part` file and the renamed copy are deleted (under `NonCancellable`) on cancel, failure or
duplicate. Only one import runs at a time.

### What inspection records (`ModelInspection`)

Model type, `supportedBackends` (for `Modality.TEXT`), NPU brand and target SoC, max context tokens, min runtime
version, text/vision/audio input, thinking support, and default temperature / top-k / top-p. A getter that throws
leaves only that field empty; if input modalities cannot be read, the whole inspection fails (EdgeDeck does not
guess whether the model accepts text).

### Target SoC (v0.2.0)

When `ModelInfo` reports no SoC, EdgeDeck reads the bundle's LiteRT build stamp, the TFLite metadata entry
`LiteRtStamp`, which records the SoC manufacturer and model (for example `Google` / `Tensor_G5`). Only if that is
missing too does it fall back to the filename (`_Google_Tensor_G5`); the Library card marks that value as taken
from the filename.

---

## Metadata vs. model bytes

| What | Where |
| :--- | :--- |
| Model bytes | `filesDir/models/<id>.litertlm` (app-private; LiteRT-LM loads this path) |
| `ModelEntry` (id, display name, source name, path, size, SHA-256, import time, inspection, inspection error) | `filesDir/datastore/library.json` |
| Per-model settings (v0.2.0: backend, generation parameters, system prompt) | EdgeDeck settings in `filesDir/datastore/` |
| Compatibility report | Computed on display, not stored |

---

## Compatibility verdict

`DefaultCompatibilityChecker` (`domain/.../DefaultCompatibilityChecker.kt`) uses only `ModelInspection` and
`DeviceProfile`. Verdicts: `COMPATIBLE`, `COMPATIBLE_WITH_WARNINGS`, `UNKNOWN`, `INCOMPATIBLE`.

| Rule | Effect |
| :--- | :--- |
| Device lacks `arm64-v8a`; model file > 90% of total RAM; model type not `LLM`; no text input; `minRuntimeVersion` newer than 0.20.0 | **Blocker**: every backend `INCOMPATIBLE` |
| File > 60% of RAM; `minRuntimeVersion` not comparable | **Warning**: `COMPATIBLE` becomes `COMPATIBLE_WITH_WARNINGS` |
| No inspection | All backends `UNKNOWN` (or `INCOMPATIBLE` if a blocker applies) |
| Backend not in `supportedBackends` | That backend `INCOMPATIBLE` |
| CPU | `COMPATIBLE` |
| GPU: `libOpenCL.so` not found / unknown | `COMPATIBLE_WITH_WARNINGS` / `COMPATIBLE` (info note) |
| NPU: brand other than Google Tensor | `INCOMPATIBLE` |
| NPU: no target SoC from any source | `UNKNOWN` |
| NPU: target SoC differs from `Build.SOC_MODEL` (normalized) | `INCOMPATIBLE` |
| NPU: dispatch library missing from APK | `INCOMPATIBLE` |
| NPU: vendor `libedgetpu_litert.so` not found | `COMPATIBLE_WITH_WARNINGS` |

The overall verdict is the best per-backend verdict. A compatible verdict does not load the model. Loading uses
exactly the backend you choose; a failure is reported, never retried on another backend.

---

## Re-inspect, rename, delete

| Action | Behaviour |
| :--- | :--- |
| Re-inspect | Runs `ModelInfo` again on the stored file and replaces `inspection` / `inspectionError`. A missing file is recorded as an inspection error |
| Rename | Changes only the display name |
| Delete | Refused while the model is loading; unloads it if loaded; removes the entry and the file; clears the active model id if it was this model. Conversations are kept |

---

## Recovery

| Situation | Behaviour |
| :--- | :--- |
| Corrupt metadata | Each DataStore uses `ReplaceFileCorruptionHandler`; unparseable JSON is replaced with the default (an empty library) |
| Model files without metadata | Re-adopted at the next start as "Recovered model" (startup recovery); duplicates are dropped |
| Leftover `.part` files (process killed mid-copy) | Deleted by startup recovery |
| Model file missing, metadata present | Re-inspect reports it; delete removes the entry |

[← Back to README](../README.md)
