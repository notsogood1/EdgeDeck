"""Builds inference/src/test/resources/fixtures/sections_multimodal.litertlm.

A minimal LiteRT-LM container (built with Google's litert_lm_builder) whose sections carry the
same `model_type` values as the official gemma-4-E2B-it_Google_Tensor_G5.litertlm multimodal
sections (prefill_decode, vision_encoder, vision_adapter, audio_encoder_hw, audio_adapter).
Each section is an empty TFLite model: the file only exercises the container header parsing.
Usage: python -I tools/make_multimodal_fixture.py <out.litertlm>   (pip install litert-lm-builder==0.20.0)
"""
import os, sys, tempfile
import flatbuffers
from litert_lm_builder import tflite_schema_py_generated as T
from litert_lm_builder import litertlm_builder as B

SECTION_TYPES = ["prefill_decode", "vision_encoder", "vision_adapter", "audio_encoder_hw", "audio_adapter"]


def empty_tflite(path: str, description: str) -> None:
    b = flatbuffers.Builder(256)
    T.ModelStartBuffersVector(b, 0); buffers = b.EndVector()
    T.ModelStartSubgraphsVector(b, 0); subgraphs = b.EndVector()
    desc = b.CreateString(description)
    T.ModelStart(b); T.ModelAddVersion(b, 3); T.ModelAddSubgraphs(b, subgraphs)
    T.ModelAddDescription(b, desc); T.ModelAddBuffers(b, buffers)
    b.Finish(T.ModelEnd(b), file_identifier=b"TFL3")
    with open(path, "wb") as f:
        f.write(b.Output())


def main(out: str) -> None:
    with tempfile.TemporaryDirectory() as d:
        builder = B.LitertLmFileBuilder()
        builder.add_system_metadata(B.Metadata(key="model_name", value="sections-fixture", dtype=B.DType.STRING))
        for t in SECTION_TYPES:
            tfl = os.path.join(d, t + ".tflite")
            empty_tflite(tfl, "EdgeDeck section fixture: " + t)
            builder.add_tflite_model(tfl, t)
        with open(out, "wb") as f:
            builder.build(f)


if __name__ == "__main__":
    main(sys.argv[1])
