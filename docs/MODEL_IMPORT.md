# Importing models

EdgeDeck loads LiteRT-LM model containers (`.litertlm`). It has no network access, so models are copied onto
the phone first and then imported through the Android file picker (Storage Access Framework).

> **Status:** nothing here has been tested on a Pixel 10. Model facts below come from the model card,
> the Google Tensor SDK v2.2 list and `litert-lm-peek`, not from running the model in EdgeDeck.

## Recommended test model

From the Hugging Face repo `litert-community/gemma-4-E2B-it-litert-lm`:

| File | Size (bytes) | Use |
|---|---|---|
| `gemma-4-E2B-it_Google_Tensor_G5.litertlm` | 3,206,299,658 | NPU on Tensor G5 (Pixel 10) |
| `gemma-4-E2B-it.litertlm` | 2,588,147,712 | CPU / GPU on Android |
| `gemma-4-E2B-it-gpu.litertlm` | — | Web-optimized per the model card; not the Android CPU/GPU file |

Tensor G5 file details:
- SHA-256 `72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191`.
- Google Tensor SDK v2.2 lists it as Gemma4 E2B, "W8A8 or W2A8", for `Tensor_G5`.
- `litert-lm-peek`: container v1.8.0, 15 sections, `llm_npu_executor_metadata` with all four NPU flags true,
  `DISPATCH_OP` + `Tensor_G5` in the prefill/decode section.
- Use it as downloaded; EdgeDeck never modifies model files.
- It is AOT-compiled for the Tensor G5 NPU. Whether it also supports CPU/GPU is shown by
  `ModelInfo.supportedBackends` after import (the Library screen's inspection section). **Unverified** on device.

## 1. Put the file on the phone

```sh
adb push gemma-4-E2B-it_Google_Tensor_G5.litertlm /sdcard/Download/
```

Any location the system file picker can open works (Downloads, a USB drive, a cloud provider's
offline file). The file needs about its own size free in app storage plus 64 MiB headroom.

## 2. Import (Library screen)

The picker is `ActivityResultContracts.OpenDocument` with MIME types `application/octet-stream`, `*/*`.
`LibraryViewModel.startImport` -> `DataStoreModelLibraryRepository.import` -> `ModelImporter`
(`data/src/main/kotlin/com/edgedeck/data/library/ModelImporter.kt`). Steps:

1. **Name check**: the provider's display name must end in `.litertlm` (case-insensitive). An unreadable name fails.
2. **Free space**: if the provider reports a size, require `size + 64 MiB <= StatFs(filesDir).availableBytes`.
3. **Copy**: stream in 1 MiB chunks to `filesDir/models/<uuid>.litertlm.part`, updating SHA-256 as it goes,
   then `flush()` + `fd.sync()`. Progress (`ImportState.Copying(bytes, total)`) is emitted every 4 MiB or 200 ms.
4. **Rename** `.part` -> `<uuid>.litertlm`.
5. **Verify** (`ImportState.Verifying`): file is non-empty, on-disk length equals bytes copied, and bytes copied
   equal the provider-reported size (when known).
6. **Duplicate check**: same SHA-256 already in the library -> fails with "already imported as ...".
7. **Inspect** (`ImportState.Inspecting`): `LiteRtModelInspector` calls `ModelInfo.from(path)` (no engine load).
   A failure is **not fatal**: the entry is saved with `inspection = null` and `inspectionError` set.
8. **Save**: entry added to `library.json` atomically; the duplicate check is repeated inside the update.
   Result: `ImportState.Done(entry)`.

**Cancel**: `LibraryViewModel.cancelImport()` cancels the job; the copy loop stops at the next chunk.
Unless the entry was saved, the `.part` file and the renamed copy are deleted (under `NonCancellable`) on
cancel, failure or duplicate. Only one import runs at a time.

### What inspection records (`ModelInspection`)

Model type, `supportedBackends` (for `Modality.TEXT`), NPU brand and SoC name, max context tokens,
min runtime version, text/vision/audio input, thinking support, default temperature / top-k / top-p.
A getter that throws leaves only that field empty; if input modalities cannot be read, the whole
inspection fails (EdgeDeck does not guess whether the model accepts text).

## Metadata vs. model bytes

- Bytes: `filesDir/models/<id>.litertlm` (app-private; LiteRT-LM loads this path).
- Metadata (`ModelEntry`: id, display name, source name, path, size, SHA-256, import time, inspection,
  inspection error): `filesDir/datastore/library.json`.
- The compatibility report is computed on display and not stored.

## Compatibility verdict

`DefaultCompatibilityChecker` (`domain/.../DefaultCompatibilityChecker.kt`) uses only `ModelInspection` and
`DeviceProfile`. Verdicts: `COMPATIBLE`, `COMPATIBLE_WITH_WARNINGS`, `UNKNOWN`, `INCOMPATIBLE`.

- **Blockers** (every backend `INCOMPATIBLE`): device lacks `arm64-v8a`; model file > 90% of total RAM;
  model type not `LLM`; no text input; `minRuntimeVersion` newer than the bundled LiteRT-LM (0.20.0).
- **Global warnings**: file > 60% of RAM; `minRuntimeVersion` not comparable. These downgrade any
  `COMPATIBLE` backend to `COMPATIBLE_WITH_WARNINGS`.
- **No inspection**: overall and all backends `UNKNOWN` (or `INCOMPATIBLE` if a blocker applies).
- **Per backend**: not in `supportedBackends` -> `INCOMPATIBLE`.
  - CPU: `COMPATIBLE`.
  - GPU: `libOpenCL.so` not found -> `COMPATIBLE_WITH_WARNINGS`; unknown -> `COMPATIBLE` (info note).
  - NPU: brand other than Google Tensor -> `INCOMPATIBLE`; no SoC name -> `UNKNOWN`; SoC name differs from
    `Build.SOC_MODEL` (normalized) -> `INCOMPATIBLE`; dispatch library missing from APK -> `INCOMPATIBLE`;
    vendor `libedgetpu_litert.so` not found -> `COMPATIBLE_WITH_WARNINGS`.
- **Overall** = best per-backend verdict.

A compatible verdict does not load the model. Loading uses exactly the backend you choose; a failure is
reported, never retried on another backend.

## Re-inspect and delete

- **Re-inspect** (`ModelLibraryRepository.reinspect`): runs `ModelInfo` again on the stored file and replaces
  `inspection` / `inspectionError`. A missing file is recorded as an inspection error.
- **Delete**: refused while that model is loading; unloads it if loaded; removes the entry from `library.json`,
  deletes the model file, and clears the active model id if it was this model. Conversations are kept.
- **Rename** changes only the display name.

## Recovery behaviour

- **Corrupt metadata**: each DataStore uses `ReplaceFileCorruptionHandler`. Unparseable JSON in
  `library.json` is replaced with an empty library. Model files in `filesDir/models/` are not deleted but are
  no longer listed; re-import them.
- **Leftover `.part` files**: cleaned up on cancel, failure and duplicate. If the process is killed mid-copy,
  the `.part` file remains: no startup sweep exists in the current code. Clearing app storage removes it.
- **Model file missing** with metadata present: re-inspect reports it; delete removes the entry.
