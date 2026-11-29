# Converting your own model

[← Back to README](../README.md)

Can a model that isn't already a `.litertlm` (for example a Hugging Face checkpoint) be converted for EdgeDeck? What works with EdgeDeck's runtime (LiteRT-LM 0.20.0), checked against Google's converter (`litert-torch` 0.10.0, `export_hf`) on 2026-11-29:

| Goal | Feasible? | Why |
| :--- | :--- | :--- |
| Non-Google model, **vision**, on GPU/CPU | **Yes: LFM2-VL** (Liquid AI) | The converter has an `lfm2_vl` extension that exports the LFM2 text decoder and the vision encoder/adapter into a `.litertlm` with `lfm2` LLM metadata, and LiteRT-LM 0.20.0 knows the LFM2 model type. Notebook: [`EdgeDeck/tools/notebooks/convert_lfm2_vl_to_litertlm.ipynb`](../EdgeDeck/tools/notebooks/convert_lfm2_vl_to_litertlm.ipynb) |
| Non-Google model, **vision + audio** | **No** (with today's tools) | In the converter's LLM path, only Gemma 4 has an audio encoder. Omni models (Qwen2.5-Omni, MiniCPM-o) export as *any-to-any* bundles (`Any2AnyMetadata`), which LiteRT-LM 0.20.0's chat engine doesn't run ("GetAny2AnyMetadata is not implemented") |
| Any converted model on the **Tensor G5 NPU** | Not with this notebook | Needs Google's NPU AOT compiler and an NPU-compiled bundle (fixed context sizes) |

## Context size after conversion

The export fixes the KV cache at `CACHE_LENGTH` (the notebook default is 8192; LFM2's trained context is 128K). In EdgeDeck the Library shows that as the model's **Max context**. **Settings → Context window** can be set to anything up to it on CPU/GPU, and a larger value is clamped. For a bigger maximum, convert again with a larger `CACHE_LENGTH`; it costs phone RAM.

## Running the notebook

* **Kaggle:** a notebook with GPU T4 (about 29 GB RAM) and internet on → upload the notebook → Run all. The conversion itself uses the CPU; the GPU session is for the RAM.
* The notebook checks RAM and disk first, installs `litert-torch==0.10.0` with the matching `litert-lm-builder` / `litert-lm-api` 0.20.0, exports, prints the bundle's sections, context and modalities, runs a short text + image test on CPU with the same runtime version EdgeDeck uses, and offers the `.litertlm` (with its SHA-256) for download.
* LFM2-VL is under the *LFM Open License v1.0*; read it before sharing the converted file. EdgeDeck doesn't ship or host converted models.

## In EdgeDeck

Import the file (Library → Import file) and load it on GPU or CPU. Images work in chat and in Live mode's camera + typed-question form; there's no audio input with this model.

[← Back to README](../README.md)
