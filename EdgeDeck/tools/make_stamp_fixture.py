"""Builds inference/src/test/resources/fixtures/stamp_tensor_g5.litertlm.

A minimal LiteRT-LM container (built with Google's litert_lm_builder) holding one TFLite
model whose metadata entry `LiteRtStamp` uses the same 250-byte layout as the official
gemma-4-E2B-it_Google_Tensor_G5.litertlm: SoC manufacturer at byte 0, SoC model at byte 125.
Usage: python -I tools/make_stamp_fixture.py <out.litertlm>   (pip install litert-lm-builder==0.20.0)
"""
import os, sys, tempfile
import flatbuffers
from litert_lm_builder import tflite_schema_py_generated as T
from litert_lm_builder import litertlm_builder as B


def stamp(manufacturer: bytes, model: bytes) -> bytes:
    data = bytearray(250)
    data[0:len(manufacturer)] = manufacturer
    data[125:125 + len(model)] = model
    return bytes(data)


def tflite_with_stamp(path: str) -> None:
    b = flatbuffers.Builder(1024)
    payload = stamp(b"Google", b"Tensor_G5")
    data_vec = b.CreateByteVector(payload)
    T.BufferStart(b); empty = T.BufferEnd(b)
    T.BufferStart(b); T.BufferAddData(b, data_vec); stamp_buf = T.BufferEnd(b)
    T.ModelStartBuffersVector(b, 2); b.PrependUOffsetTRelative(stamp_buf); b.PrependUOffsetTRelative(empty)
    buffers = b.EndVector()
    name = b.CreateString("LiteRtStamp")
    T.MetadataStart(b); T.MetadataAddName(b, name); T.MetadataAddBuffer(b, 1); md = T.MetadataEnd(b)
    T.ModelStartMetadataVector(b, 1); b.PrependUOffsetTRelative(md); metadata = b.EndVector()
    T.ModelStartSubgraphsVector(b, 0); subgraphs = b.EndVector()
    desc = b.CreateString("EdgeDeck LiteRtStamp test fixture")
    T.ModelStart(b); T.ModelAddVersion(b, 3); T.ModelAddSubgraphs(b, subgraphs)
    T.ModelAddDescription(b, desc); T.ModelAddBuffers(b, buffers); T.ModelAddMetadata(b, metadata)
    b.Finish(T.ModelEnd(b), file_identifier=b"TFL3")
    with open(path, "wb") as f:
        f.write(b.Output())


def main(out: str) -> None:
    with tempfile.TemporaryDirectory() as d:
        tfl = os.path.join(d, "model.tflite")
        tflite_with_stamp(tfl)
        builder = B.LitertLmFileBuilder()
        builder.add_system_metadata(B.Metadata(key="model_name", value="stamp-fixture", dtype=B.DType.STRING))
        builder.add_tflite_model(tfl, "prefill_decode")
        with open(out, "wb") as f:
            builder.build(f)


if __name__ == "__main__":
    main(sys.argv[1])
