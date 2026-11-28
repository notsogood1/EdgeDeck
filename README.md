# EdgeDeck

On-device LLM chat for the Pixel 10 (Tensor G5), built on Google AI Edge **LiteRT-LM 0.20.0** over
**LiteRT 2.4.0**, with the Google Tensor dispatch runtime **2.4.0** for the TPU/NPU path.
Kotlin · Jetpack Compose · Material 3 · Coroutines/Flow · DataStore · Koin. Local-first: no network permission, no telemetry.

## Layout
| Path | What |
|---|---|
| `EdgeDeck/` | Android project (`:domain`, `:data`, `:inference`, `:app`) |
| Release `v0.1.0` | `EdgeDeck-debug.apk` (debug build, arm64-v8a) — attached to the GitHub release, not committed |
| `docs/VERSIONS.md` | Exact versions |
| `docs/ARCHITECTURE.md` | Layers, DI, data flow, backend state ladder |
| `docs/MODEL_IMPORT.md` | Getting a `.litertlm` in, validation, compatibility, recovery |
| `docs/INFERENCE.md` | LiteRT-LM usage, backends, NPU/TPU, telemetry, evidence |
| `docs/AAPT2_ARM64.md` | Native aapt2 for this ARM64 build host |
| `docs/TEST_RESULTS.md` | Build + unit test results |
| `docs/KNOWN_LIMITATIONS.md` | What is unverified / by design |
| `docs/PIXEL10_INSTALL.md` | Install + ADB verification steps |
| `toolchain/` | CMake, Gradle, aapt2 build (`aapt2-build/`), installed `bin/aapt2` |


## Model (not included)
EdgeDeck ships no model. Download the official Tensor_G5 bundle (3.2 GB, Apache-2.0 per its model card;
too large for GitHub) from Hugging Face and import it in the app:
```bash
curl -L -o gemma-4-E2B-it_Google_Tensor_G5.litertlm \
  https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it_Google_Tensor_G5.litertlm
sha256sum gemma-4-E2B-it_Google_Tensor_G5.litertlm   # 72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191
```
See docs/MODEL_IMPORT.md and docs/PIXEL10_INSTALL.md.

## Build (this machine)
```bash
cd ~/edgedeck/EdgeDeck
./gradlew assembleDebug :domain:test testDebugUnitTest
# requires ~/.gradle/gradle.properties:
#   android.aapt2FromMavenOverride=$HOME/edgedeck/toolchain/bin/aapt2
#   org.gradle.java.home=/usr/lib/jvm/java-21-openjdk-arm64
```

Status: builds and passes unit tests; **not yet tested on a physical Pixel 10** (TPU execution unverified).
