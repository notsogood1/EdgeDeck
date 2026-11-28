package com.edgedeck.data.store

import kotlinx.serialization.json.Json

/**
 * JSON configuration shared by every EdgeDeck store. Unknown keys are ignored so older
 * builds can read files written by newer ones; defaults are encoded so files are explicit.
 */
val StoreJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}
