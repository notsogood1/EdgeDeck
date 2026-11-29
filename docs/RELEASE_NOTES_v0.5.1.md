**EdgeDeck v0.5.1** fixes a crash in the chat screen when a reply finished ([#12](https://github.com/notsogood1/EdgeDeck/issues/12)). Installs over v0.5.0 in place.

> [!IMPORTANT]
> Small patch release: only this fix. EdgeDeck ships no model.

## 🐛 Fixes
* **Chat crash when a reply finished** ([#12](https://github.com/notsogood1/EdgeDeck/issues/12)): the app could close with `IllegalArgumentException: Key "…" was already used` from the chat message list.
    * **Cause:** the finished reply was saved with the same id as its live placeholder, and the placeholder was cleared only afterwards. For a moment the list held two rows with one key. v0.5.0 made this likely, because replies now run app-wide off the main thread so they keep going when you leave the app.
    * **Fix:** the chat list never shows two rows with the same key, and the placeholder is cleared at the moment the reply is saved. A reply is never appended twice, and the Hugging Face results list is deduplicated the same way.

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.5.1.apk` — release build, `com.edgedeck.app` 0.5.1 (12), arm64-v8a, minSdk 31 | 136,079,001 bytes | `1cbc6ecff75adc3267a69f0d05e3bfc241e681a1b069fa8cbe76a499734d2854` |
| `LICENSE` — Mozilla Public License 2.0 | | |
| `THIRD_PARTY_NOTICES.md` — licenses of bundled libraries | | |

SHA-256: `1cbc6ecff75adc3267a69f0d05e3bfc241e681a1b069fa8cbe76a499734d2854`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as previous releases) · 441 unit tests passing (JVM) · Stack unchanged from v0.5.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.5.0...v0.5.1
