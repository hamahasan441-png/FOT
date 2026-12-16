package com.fot.core.network

import kotlinx.serialization.json.Json

/** Canonical JSON configuration for FOT API contracts. Unknown fields are ignored for forward compatibility. */
val FotJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = false
}
