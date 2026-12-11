**EdgeDeck v0.5.5** includes security hardening for imports, model inspection, bounded network responses and offline speech. Installs over v0.5.4 in place.

> [!IMPORTANT]
> Small patch release: security hardening only, plus a longer app comparison in the README. EdgeDeck ships no model.

## 🐛 Fixes
* **Import can't fill the phone's storage** (CWE-400): a picked document is copied with two checks. The stream can't exceed the size the file provider reported, and free space is re-checked every 64 MiB so the copy stops before less than 64 MiB would be left. The partial file is deleted.
* **Model files can't exhaust memory during inspection** (CWE-770): EdgeDeck's `.litertlm` reader caps the `LiteRtStamp` buffer (inline or external) and every string it reads at 4 KiB.
* **Bounded network responses** (CWE-770): Hugging Face API responses are read up to 8 MiB, and GitHub update-check responses up to 4 MiB, instead of being buffered without limit.
* **Live mode speaks only with offline voices** (CWE-359): EdgeDeck no longer falls back to a default text-to-speech voice that needs the network, or doesn't say. Without an offline voice, spoken replies are off and Live mode says how to install one, so reply text never goes to an online voice.

## 🔧 Changes
* **README:** the comparison now also covers Chatbox (taken as the app meant by "box"), Jan, Ollama, LM Studio, Private LLM, Locally AI and Liquid Apollo, checked against their own pages.

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.5.5.apk` — release build, `com.edgedeck.app` 0.5.5 (16), arm64-v8a, minSdk 31 | 136,088,737 bytes | `dedacd287136e70f1e6ae517b80e4ddaaf7842978eb49428ba860d6721e2714a` |
| `LICENSE` — Mozilla Public License 2.0 | | |
| `THIRD_PARTY_NOTICES.md` — licenses of bundled libraries | | |

SHA-256: `dedacd287136e70f1e6ae517b80e4ddaaf7842978eb49428ba860d6721e2714a`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as previous releases) · 452 unit tests passing (JVM) · Stack unchanged from v0.5.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.5.4...v0.5.5
