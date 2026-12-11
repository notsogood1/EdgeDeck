**EdgeDeck v0.4.3** continues the Pixel 10 NPU load fix ([#1](https://github.com/notsogood1/EdgeDeck/issues/1)): it declares the Google Tensor vendor libraries Google's own app uses, retries a failed NPU load with the encoders off the NPU, and captures on-device diagnostics if it still fails. Installs over v0.4.2 in place.

> [!NOTE]
> **Historical release record:** Qualcomm/S26 runtime details and device-support claims in this note are not current. The current source targets Pixel 10 / Google Tensor G5 for NPU use.

> [!IMPORTANT]
> v0.4.2 still failed with the same error, so the v0.4.2 context fix was not the cause. The cause is **not yet confirmed**: v0.4.3 targets the most likely one and collects what's needed to pin it down. Untested on a phone. EdgeDeck ships no model.

## 🔥 What's New: v0.4.3
* **📚 Tensor vendor libraries declared**: `libedgetpu_tachyon.google.so` and `libedgetpu_client.google.so` are now in the manifest (`uses-native-library`, not required), as in Google's AI Edge Gallery. The LiteRT Google Tensor dispatch loads `libedgetpu_litert.so` ("southbound") and can enable Tachyon. The v0.4.1/v0.4.2 failure is in tensor-buffer creation for the NPU text decoder, whose requirements come from that stack.
* **🪜 NPU load retries (decoder stays on the NPU)**: if engine creation fails, EdgeDeck retries with vision GPU + audio CPU (LiteRT-LM's defaults), then text only. The configuration that loaded and every one that failed are shown on Home and in the Library. The main backend is never switched.
* **🩺 NPU diagnostics**: if every configuration fails, the error has **Show / Copy NPU diagnostics**:
    * device and SoC,
    * the LiteRT libraries in the APK,
    * whether each Tensor vendor library exists and can be loaded by the app,
    * EdgeDeck's own native log for the load (verbose during the retries).
  
  Please paste it into [#1](https://github.com/notsogood1/EdgeDeck/issues/1).

## 🔧 Changes
* Investigation notes in [#1](https://github.com/notsogood1/EdgeDeck/issues/1):
    * Tensor dispatch 2.4.0 and 2.4.1 are byte-identical, and LiteRT 2.4.0/2.4.1 export an identical runtime function table (183 entries), so the v0.3.1 runtime bump didn't change the NPU path.
    * The bundle's `LiteRtStamp` carries only `Google | Tensor_G5`, with no compiler version.
    * No newer LiteRT-LM, LiteRT or dispatch is published.

## 🐛 Fixes
* Possible fix for [#1](https://github.com/notsogood1/EdgeDeck/issues/1), not yet confirmed. If a reduced configuration loads, the app says which one.

## ⚠️ Known issues
* If the NPU loads only text-only, image and audio input are off for that load. See [Known limitations](https://github.com/notsogood1/EdgeDeck/blob/main/docs/KNOWN_LIMITATIONS.md).

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.4.3.apk` — release build, `com.edgedeck.app` 0.4.3 (9), arm64-v8a, minSdk 31 | 135,944,041 bytes | `54e84adf97a9dd9505771c0c7d768ee236fdfb65055fb9e542bf946eeba106ae` |

SHA-256: `54e84adf97a9dd9505771c0c7d768ee236fdfb65055fb9e542bf946eeba106ae`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as previous releases) · 428 unit tests passing (JVM) · Stack: LiteRT-LM 0.20.0, LiteRT 2.4.1, Tensor dispatch 2.4.1, Qualcomm dispatch 2.4.1, QNN 2.52.0, CameraX 1.7.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.4.2...v0.4.3
